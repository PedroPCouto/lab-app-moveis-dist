package br.com.pucminas.iceibank.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.model.Conta;
import br.com.pucminas.iceibank.model.Participacao;
import jakarta.annotation.PreDestroy;

@Service
public class Participante {
    private static final Logger log = LoggerFactory.getLogger(Participante.class);

    private final EstadoDuravel estado;
    private final RelogioVetorial relogio;
    private final RegistroEventos registro;
    private final ClienteInterno cliente;
    private final Falhas falhas;
    private final long intervaloResolucaoMs;

    private final Set<String> avisouBloqueio = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean resolvendo = new AtomicBoolean(false);
    private final ScheduledExecutorService agenda = Executors.newSingleThreadScheduledExecutor(tarefa -> {
        Thread thread = new Thread(tarefa, "2pc-resolucao");
        thread.setDaemon(true);
        return thread;
    });

    public Participante(EstadoDuravel estado, RelogioVetorial relogio, RegistroEventos registro,
                        ClienteInterno cliente, Falhas falhas, IceibankProperties propriedades) {
        this.estado = estado;
        this.relogio = relogio;
        this.registro = registro;
        this.cliente = cliente;
        this.falhas = falhas;
        this.intervaloResolucaoMs = propriedades.tpc().intervaloResolucao().toMillis();
    }

    public Tpc.Voto preparar(Tpc.PedidoPreparar pedido) {
        return estado.comTrava(() -> {
            if (pedido.vetorEnvio() != null) {
                relogio.aoReceber(pedido.vetorEnvio());
            }
            Tpc.Operacao operacao = pedido.operacao();
            String chave = Participacao.chave(pedido.txId(), operacao.tipo());
            Participacao existente = estado.participacoes().get(chave);
            if (existente != null) {
                boolean abortada = Participacao.ABORTADO.equals(existente.estado);
                return new Tpc.Voto(abortada ? Tpc.NAO : Tpc.SIM, abortada ? existente.motivo : null,
                        relogio.aoEnviar());
            }

            Conta conta = estado.contas().get(operacao.idConta());
            String motivo = null;
            if (conta == null) {
                motivo = "Conta " + operacao.idConta() + " nao encontrada nesta agencia.";
            } else if (Tpc.DEBITO.equals(operacao.tipo()) && !conta.temSaldo(operacao.valor())) {
                motivo = "Saldo insuficiente.";
            }

            if (motivo != null) {
                estado.participacoes().put(chave, new Participacao(pedido.txId(), pedido.coordenador(), operacao,
                        Participacao.ABORTADO, motivo));
                estado.salvar();
                registro.registrar("2PC_VOTO_NAO", relogio.eventoLocal(), ContaService.detalhes(
                        "txId", pedido.txId(), "tipo", operacao.tipo(), "idConta", operacao.idConta(),
                        "valor", operacao.valor(), "motivo", motivo));
                return new Tpc.Voto(Tpc.NAO, motivo, relogio.aoEnviar());
            }

            if (Tpc.DEBITO.equals(operacao.tipo())) {
                conta.reservar(operacao.valor());
            }
            estado.participacoes().put(chave, new Participacao(pedido.txId(), pedido.coordenador(), operacao,
                    Participacao.PREPARADO, null));
            estado.salvar();
            registro.registrar("2PC_VOTO_SIM", relogio.eventoLocal(), ContaService.detalhes(
                    "txId", pedido.txId(), "tipo", operacao.tipo(), "idConta", operacao.idConta(),
                    "valor", operacao.valor(), "reservado", conta.getReservado()));
            falhas.falhar(Falhas.PARTICIPANTE_APOS_VOTAR);
            return new Tpc.Voto(Tpc.SIM, null, relogio.aoEnviar());
        });
    }

    public Tpc.RespostaDecisao decidir(Tpc.PedidoDecisao pedido) {
        return estado.comTrava(() -> {
            if (pedido.vetorEnvio() != null) {
                relogio.aoReceber(pedido.vetorEnvio());
            }
            List<Participacao> minhas = estado.participacoes().values().stream()
                    .filter(p -> p.txId.equals(pedido.txId()))
                    .toList();
            if (minhas.isEmpty()) {
                if (Tpc.ABORT.equals(pedido.decisao())) {
                    return new Tpc.RespostaDecisao(true, null, relogio.aoEnviar());
                }
                return new Tpc.RespostaDecisao(null, "Transacao desconhecida por este participante.", null);
            }

            falhas.falhar(Falhas.PARTICIPANTE_ANTES_DE_APLICAR);
            boolean commit = Tpc.COMMIT.equals(pedido.decisao());
            for (Participacao p : minhas) {
                if (!Participacao.PREPARADO.equals(p.estado)) {
                    continue;
                }
                Conta conta = estado.contas().get(p.operacao.idConta());
                boolean debito = Tpc.DEBITO.equals(p.operacao.tipo());
                if (commit) {
                    if (debito) {
                        conta.debitar(p.operacao.valor());
                        conta.liberar(p.operacao.valor());
                    } else {
                        conta.creditar(p.operacao.valor());
                    }
                    p.estado = Participacao.COMMITADO;
                } else {
                    if (debito) {
                        conta.liberar(p.operacao.valor());
                    }
                    p.estado = Participacao.ABORTADO;
                }
                p.atualizadaEm = java.time.Instant.now().toString();
                registro.registrar("2PC_" + pedido.decisao() + "_APLICADO", relogio.eventoLocal(),
                        ContaService.detalhes("txId", p.txId, "tipo", p.operacao.tipo(),
                                "idConta", p.operacao.idConta(), "valor", p.operacao.valor(),
                                "novoSaldo", conta.getSaldo(), "reservado", conta.getReservado()));
            }
            estado.salvar();
            return new Tpc.RespostaDecisao(true, null, relogio.aoEnviar());
        });
    }

    public void resolverEmDuvida() {
        if (!resolvendo.compareAndSet(false, true)) {
            return;
        }
        try {
            Map<String, Integer> emDuvida = estado.comTrava(() -> estado.participacoes().values().stream()
                    .filter(p -> Participacao.PREPARADO.equals(p.estado))
                    .collect(Collectors.toMap(p -> p.txId, p -> p.coordenador, (a, b) -> a, LinkedHashMap::new)));
            emDuvida.forEach(this::consultarCoordenador);
        } finally {
            resolvendo.set(false);
        }
    }

    private void consultarCoordenador(String txId, int coordenador) {
        try {
            Tpc.Status status = cliente.status(coordenador, txId);
            if (Tpc.COMMIT.equals(status.decisao()) || Tpc.ABORT.equals(status.decisao())) {
                registro.registrar("2PC_RESOLVIDA_POR_CONSULTA", relogio.eventoLocal(), ContaService.detalhes(
                        "txId", txId, "coordenador", coordenador, "decisao", status.decisao(),
                        "observacao", status.observacao()));
                decidir(new Tpc.PedidoDecisao(txId, status.decisao(), null));
                avisouBloqueio.remove(txId);
            }
        } catch (Exception erro) {
            if (avisouBloqueio.add(txId)) {
                registro.registrar("2PC_BLOQUEADA_AGUARDANDO_COORDENADOR", relogio.eventoLocal(),
                        ContaService.detalhes("txId", txId, "coordenador", coordenador,
                                "erro", erro.toString()));
            }
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void iniciarResolucao() {
        agenda.scheduleWithFixedDelay(this::resolverSemDerrubarOAgendamento, 0, intervaloResolucaoMs,
                TimeUnit.MILLISECONDS);
    }

    private void resolverSemDerrubarOAgendamento() {
        try {
            resolverEmDuvida();
        } catch (RuntimeException erro) {
            log.warn("Falha na resolucao de transacoes em duvida: {}", erro.toString());
        }
    }

    @PreDestroy
    public void encerrar() {
        agenda.shutdownNow();
    }
}
