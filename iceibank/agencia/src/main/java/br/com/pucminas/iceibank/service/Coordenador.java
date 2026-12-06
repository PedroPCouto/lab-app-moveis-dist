package br.com.pucminas.iceibank.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.model.Coordenacao;
import br.com.pucminas.iceibank.model.Coordenacao.ParticipanteTx;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

@Service
public class Coordenador {
    private static final Logger log = LoggerFactory.getLogger(Coordenador.class);

    private final int idAgencia;
    private final EstadoDuravel estado;
    private final RelogioVetorial relogio;
    private final RegistroEventos registro;
    private final ClienteInterno cliente;
    private final Falhas falhas;
    private final Consumer<Coordenacao> aoDecidir;
    private final long intervaloReentregaMs;

    private final AtomicBoolean reentregando = new AtomicBoolean(false);
    private final ExecutorService chamadas = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService agenda = Executors.newSingleThreadScheduledExecutor(tarefa -> {
        Thread thread = new Thread(tarefa, "2pc-reentrega");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    public Coordenador(AgenciaConfig config, EstadoDuravel estado, RelogioVetorial relogio, RegistroEventos registro,
                       ClienteInterno cliente, Falhas falhas, EventosNuvem eventosNuvem,
                       IceibankProperties propriedades) {
        this(config.getIdAgencia(), estado, relogio, registro, cliente, falhas, eventosNuvem::publicarDecisao,
                propriedades.tpc().intervaloReentrega().toMillis());
    }

    public Coordenador(int idAgencia, EstadoDuravel estado, RelogioVetorial relogio, RegistroEventos registro,
                       ClienteInterno cliente, Falhas falhas, Consumer<Coordenacao> aoDecidir,
                       long intervaloReentregaMs) {
        this.idAgencia = idAgencia;
        this.estado = estado;
        this.relogio = relogio;
        this.registro = registro;
        this.cliente = cliente;
        this.falhas = falhas;
        this.aoDecidir = aoDecidir;
        this.intervaloReentregaMs = intervaloReentregaMs;
    }

    public Tpc.Resultado coordenar(int idOrigem, int idDestino, BigDecimal valor) {
        Coordenacao coord = new Coordenacao();
        coord.txId = UUID.randomUUID().toString();
        coord.estado = Coordenacao.PREPARANDO;
        coord.idOrigem = idOrigem;
        coord.idDestino = idDestino;
        coord.valor = valor;
        coord.criadaEm = Instant.now().toString();
        coord.participantes.add(new ParticipanteTx(AgenciaConfig.agenciaResponsavel(idOrigem),
                new Tpc.Operacao(Tpc.DEBITO, idOrigem, valor)));
        coord.participantes.add(new ParticipanteTx(AgenciaConfig.agenciaResponsavel(idDestino),
                new Tpc.Operacao(Tpc.CREDITO, idDestino, valor)));

        estado.comTrava(() -> {
            estado.coordenacoes().put(coord.txId, coord);
            estado.salvar();
        });
        registro.registrar("2PC_INICIO", relogio.eventoLocal(), ContaService.detalhes(
                "txId", coord.txId, "idOrigem", idOrigem, "idDestino", idDestino, "valor", valor,
                "participantes", coord.participantes.stream().map(p -> p.agencia).toList()));

        emParalelo(coord.participantes, p -> pedirVoto(coord.txId, p));
        falhas.falhar(Falhas.COORDENADOR_ANTES_DE_DECIDIR);

        estado.comTrava(() -> {
            boolean todosSim = coord.participantes.stream().allMatch(p -> Tpc.SIM.equals(p.voto));
            coord.decisao = todosSim ? Tpc.COMMIT : Tpc.ABORT;
            coord.estado = Coordenacao.DECIDIDA;
            estado.salvar();
        });
        registro.registrar("2PC_DECISAO_" + coord.decisao, relogio.eventoLocal(), ContaService.detalhes(
                "txId", coord.txId, "votos", coord.participantes.stream().map(p -> p.voto).toList()));
        falhas.falhar(Falhas.COORDENADOR_APOS_DECIDIR);
        publicarSemAfetarOProtocolo(coord);

        emParalelo(coord.participantes, p -> entregarDecisao(coord, p));
        concluirSeTudoConfirmado(coord);
        return resumo(coord);
    }

    private void pedirVoto(String txId, ParticipanteTx p) {
        String voto;
        String motivo;
        try {
            int[] vetorEnvio = relogio.aoEnviar();
            registro.registrar("2PC_PREPARAR_ENVIADO", vetorEnvio, ContaService.detalhes(
                    "txId", txId, "para", p.agencia, "tipo", p.operacao.tipo(), "idConta", p.operacao.idConta(),
                    "valor", p.operacao.valor()));
            Tpc.Voto resposta = cliente.preparar(p.agencia,
                    new Tpc.PedidoPreparar(txId, p.operacao, idAgencia, vetorEnvio));
            if (resposta.vetorEnvio() != null) {
                relogio.aoReceber(resposta.vetorEnvio());
            }
            voto = Tpc.SIM.equals(resposta.voto()) ? Tpc.SIM : Tpc.NAO;
            motivo = resposta.motivo();
            registro.registrar("2PC_VOTO_RECEBIDO", relogio.eventoLocal(), ContaService.detalhes(
                    "txId", txId, "de", p.agencia, "tipo", p.operacao.tipo(), "voto", voto, "motivo", motivo));
        } catch (Exception erro) {
            voto = Tpc.NAO;
            motivo = "Agencia " + p.agencia + " nao respondeu a tempo.";
            registro.registrar("2PC_VOTO_TIMEOUT", relogio.eventoLocal(), ContaService.detalhes(
                    "txId", txId, "agencia", p.agencia, "erro", erro.toString()));
        }
        String votoFinal = voto;
        String motivoFinal = motivo;
        estado.comTrava(() -> {
            p.voto = votoFinal;
            p.motivo = motivoFinal;
        });
    }

    private void entregarDecisao(Coordenacao coord, ParticipanteTx p) {
        if (p.confirmou) {
            return;
        }
        try {
            int[] vetorEnvio = relogio.aoEnviar();
            registro.registrar("2PC_DECISAO_ENVIADA", vetorEnvio, ContaService.detalhes(
                    "txId", coord.txId, "para", p.agencia, "decisao", coord.decisao));
            Tpc.RespostaDecisao resposta = cliente.decidir(p.agencia,
                    new Tpc.PedidoDecisao(coord.txId, coord.decisao, vetorEnvio));
            if (resposta.vetorEnvio() != null) {
                relogio.aoReceber(resposta.vetorEnvio());
            }
            estado.comTrava(() -> {
                p.confirmou = true;
            });
        } catch (Exception erro) {
            log.debug("Decisao de {} nao entregue a agencia {}: {}", coord.txId, p.agencia, erro.toString());
        }
    }

    private void concluirSeTudoConfirmado(Coordenacao coord) {
        boolean concluiu = estado.comTrava(() -> {
            if (Coordenacao.DECIDIDA.equals(coord.estado)
                    && coord.participantes.stream().allMatch(p -> p.confirmou)) {
                coord.estado = Coordenacao.CONCLUIDA;
                estado.salvar();
                return true;
            }
            return false;
        });
        if (concluiu) {
            registro.registrar("2PC_CONCLUIDA", relogio.eventoLocal(), ContaService.detalhes(
                    "txId", coord.txId, "decisao", coord.decisao));
        }
    }

    private Tpc.Resultado resumo(Coordenacao coord) {
        return estado.comTrava(() -> new Tpc.Resultado(
                coord.txId,
                coord.decisao,
                idAgencia,
                coord.participantes.stream().filter(p -> !Tpc.SIM.equals(p.voto)).map(p -> p.motivo)
                        .filter(Objects::nonNull).distinct().toList(),
                coord.participantes.stream().filter(p -> !p.confirmou).map(p -> p.agencia).distinct().toList()));
    }

    private void publicarSemAfetarOProtocolo(Coordenacao coord) {
        try {
            aoDecidir.accept(coord);
        } catch (RuntimeException erro) {
            log.warn("Falha ao notificar a decisao de {}: {}", coord.txId, erro.toString());
        }
    }

    public void reentregarPendentes() {
        if (!reentregando.compareAndSet(false, true)) {
            return;
        }
        try {
            List<Coordenacao> decididas = estado.comTrava(() -> estado.coordenacoes().values().stream()
                    .filter(c -> Coordenacao.DECIDIDA.equals(c.estado))
                    .toList());
            for (Coordenacao coord : decididas) {
                List<ParticipanteTx> pendentes = estado.comTrava(() -> coord.participantes.stream()
                        .filter(p -> !p.confirmou).toList());
                emParalelo(pendentes, p -> entregarDecisao(coord, p));
                concluirSeTudoConfirmado(coord);
            }
        } finally {
            reentregando.set(false);
        }
    }

    @PostConstruct
    public void recuperar() {
        List<String> abortadas = estado.comTrava(() -> {
            List<Coordenacao> emAndamento = estado.coordenacoes().values().stream()
                    .filter(c -> Coordenacao.PREPARANDO.equals(c.estado))
                    .toList();
            for (Coordenacao coord : emAndamento) {
                coord.decisao = Tpc.ABORT;
                coord.estado = Coordenacao.DECIDIDA;
            }
            if (!emAndamento.isEmpty()) {
                estado.salvar();
            }
            return emAndamento.stream().map(c -> c.txId).toList();
        });
        for (String txId : abortadas) {
            registro.registrar("2PC_ABORTO_PRESUMIDO", relogio.eventoLocal(), ContaService.detalhes(
                    "txId", txId, "motivo", "coordenador reiniciou sem decisao gravada"));
        }
    }

    public Tpc.Status statusDe(String txId) {
        return estado.comTrava(() -> {
            Coordenacao coord = estado.coordenacoes().get(txId);
            if (coord == null) {
                return new Tpc.Status(Tpc.ABORT, "transacao desconhecida (aborto presumido)");
            }
            if (coord.decisao != null) {
                return new Tpc.Status(coord.decisao, null);
            }
            return new Tpc.Status(Tpc.EM_ANDAMENTO, null);
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void iniciarReentrega() {
        agenda.scheduleWithFixedDelay(this::reentregarSemDerrubarOAgendamento, intervaloReentregaMs,
                intervaloReentregaMs, TimeUnit.MILLISECONDS);
    }

    private void reentregarSemDerrubarOAgendamento() {
        try {
            reentregarPendentes();
        } catch (RuntimeException erro) {
            log.warn("Falha na reentrega de decisoes: {}", erro.toString());
        }
    }

    private void emParalelo(List<ParticipanteTx> participantes, Consumer<ParticipanteTx> acao) {
        CompletableFuture.allOf(participantes.stream()
                .map(p -> CompletableFuture.runAsync(() -> acao.accept(p), chamadas))
                .toArray(CompletableFuture[]::new)).join();
    }

    @PreDestroy
    public void encerrar() {
        agenda.shutdownNow();
        chamadas.shutdownNow();
    }
}
