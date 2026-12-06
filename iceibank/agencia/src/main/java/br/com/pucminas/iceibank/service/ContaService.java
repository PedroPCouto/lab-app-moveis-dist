package br.com.pucminas.iceibank.service;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.dto.ContaComVetor;
import br.com.pucminas.iceibank.exception.ApiException;
import br.com.pucminas.iceibank.exception.ConflitoSincronizacaoException;
import br.com.pucminas.iceibank.model.Autenticacao;
import br.com.pucminas.iceibank.model.Conta;
import br.com.pucminas.iceibank.model.Evento;

@Service
public class ContaService {
    private final Map<Integer, Conta> contas;
    private final EstadoDuravel estado;
    private final AgenciaConfig config;
    private final RelogioVetorial relogio;
    private final RegistroEventos registro;

    public ContaService(AgenciaConfig config, RelogioVetorial relogio, RegistroEventos registro,
                        EstadoDuravel estado) {
        this.config = config;
        this.relogio = relogio;
        this.registro = registro;
        this.estado = estado;
        this.contas = estado.contas();
    }

    public EstadoDuravel estado() {
        return estado;
    }

    public Conta criar(int id, String nomeAluno, BigDecimal saldoInicial, Autenticacao auth) {
        if (AgenciaConfig.agenciaResponsavel(id) != config.getIdAgencia()) {
            throw ApiException.requisicaoInvalida("Conta " + id + " nao pertence a esta agencia. "
                    + "Responsavel: agencia " + AgenciaConfig.agenciaResponsavel(id) + ".");
        }
        String nome = (nomeAluno == null || nomeAluno.isBlank()) ? auth.nome() : nomeAluno;
        return estado.comTrava(() -> {
            if (contas.containsKey(id)) {
                throw ApiException.conflito("Conta ja existe.");
            }
            Conta conta = new Conta(id, nome, auth.sujeito(), saldoInicial);
            int[] ts = relogio.eventoLocal();
            contas.put(id, conta);
            estado.salvar();
            registro.registrar("CRIAR_CONTA", ts, detalhes(
                    "id", id, "nomeAluno", nome, "dono", auth.sujeito(), "saldoInicial", conta.getSaldo()));
            return conta;
        });
    }

    public Conta buscar(int id) {
        return procurar(id).orElseThrow(() -> ApiException.naoEncontrado("Conta nao encontrada nesta agencia."));
    }

    public Optional<Conta> procurar(int id) {
        return Optional.ofNullable(contas.get(id));
    }

    public Conta buscarDoUsuario(int id, Autenticacao auth) {
        Conta conta = buscar(id);
        if (!conta.getDono().equals(auth.sujeito())) {
            throw ApiException.proibido("Conta " + id + " nao pertence ao usuario autenticado.");
        }
        return conta;
    }

    public List<Conta> contasDoUsuario(Autenticacao auth) {
        return contas.values().stream()
                .filter(c -> c.getDono().equals(auth.sujeito()))
                .sorted(Comparator.comparingInt(Conta::getId))
                .toList();
    }

    public Conta depositar(int id, BigDecimal valor, Autenticacao auth) {
        Conta conta = buscarDoUsuario(id, auth);
        estado.comTrava(() -> {
            int[] ts = relogio.eventoLocal();
            conta.creditar(valor);
            estado.salvar();
            registro.registrar("DEPOSITO", ts, detalhes(
                    "id", id, "valor", valor, "novoSaldo", conta.getSaldo()));
        });
        return conta;
    }

    public Conta sacar(int id, BigDecimal valor, Autenticacao auth) {
        Conta conta = buscarDoUsuario(id, auth);
        estado.comTrava(() -> {
            if (!conta.temSaldo(valor)) {
                throw saldoInsuficiente(conta);
            }
            int[] ts = relogio.eventoLocal();
            conta.debitar(valor);
            estado.salvar();
            registro.registrar("SAQUE", ts, detalhes(
                    "id", id, "valor", valor, "novoSaldo", conta.getSaldo()));
        });
        return conta;
    }

    public static ApiException saldoInsuficiente(Conta conta) {
        if (conta.getReservado().signum() > 0) {
            return ApiException.naoProcessavel("Saldo insuficiente: R$ " + conta.getReservado()
                    + " estao reservados por transferencias em andamento (disponivel: R$ "
                    + conta.getDisponivel() + ").");
        }
        return ApiException.naoProcessavel("Saldo insuficiente.");
    }

    public ContaComVetor comVetor(Conta conta) {
        return estado.comTrava(() -> ContaComVetor.de(conta, relogio.valorAtual()));
    }

    public List<ContaComVetor> contasDoUsuarioComVetor(Autenticacao auth) {
        return contasDoUsuario(auth).stream().map(this::comVetor).toList();
    }

    public void verificarVetor(Conta conta, int[] vetorConhecido) {
        validarTamanho(vetorConhecido);
        int[] atual = relogio.valorAtual();
        RelogioVetorial.Relacao relacao = RelogioVetorial.comparar(vetorConhecido, atual);
        if (relacao != RelogioVetorial.Relacao.IGUAIS) {
            throw new ConflitoSincronizacaoException(vetorConhecido, atual, relacao, comVetor(conta));
        }
    }

    public int[] eventoLocalSeNadaMudou(Conta conta, int[] vetorConhecido) {
        return relogio.eventoLocalSeIgual(vetorConhecido).orElseThrow(() -> {
            int[] atual = relogio.valorAtual();
            return new ConflitoSincronizacaoException(vetorConhecido, atual,
                    RelogioVetorial.comparar(vetorConhecido, atual), comVetor(conta));
        });
    }

    public ContaComVetor aplicarSincronizado(Conta conta, String tipo, BigDecimal valor, int[] vetorConhecido,
                                             String idOperacao) {
        return estado.comTrava(() -> {
            verificarVetor(conta, vetorConhecido);
            boolean deposito = "DEPOSITO".equals(tipo);
            if (!deposito && !conta.temSaldo(valor)) {
                throw saldoInsuficiente(conta);
            }
            int[] ts = eventoLocalSeNadaMudou(conta, vetorConhecido);
            if (deposito) {
                conta.creditar(valor);
            } else {
                conta.debitar(valor);
            }
            estado.salvar();
            registro.registrar("SINCRONIZACAO_OFFLINE", ts, detalhes(
                    "id", conta.getId(), "tipo", tipo, "valor", valor, "idOperacao", idOperacao,
                    "vetorConhecido", Arrays.stream(vetorConhecido).boxed().toList(),
                    "novoSaldo", conta.getSaldo()));
            return ContaComVetor.de(conta, ts);
        });
    }

    private void validarTamanho(int[] vetor) {
        if (vetor == null || vetor.length != AgenciaConfig.NUMERO_AGENCIAS) {
            throw ApiException.requisicaoInvalida("vetorConhecido deve ter " + AgenciaConfig.NUMERO_AGENCIAS
                    + " posicoes (uma por agencia).");
        }
    }

    public List<Evento> historico(int id, int limite) {
        return registro.eventos().reversed().stream()
                .filter(evento -> envolveConta(evento, id))
                .limit(limite)
                .toList();
    }

    private boolean envolveConta(Evento evento, int id) {
        Map<String, Object> detalhes = evento.detalhes();
        return List.of("id", "idConta", "idOrigem", "idDestino").stream()
                .map(detalhes::get)
                .anyMatch(valor -> valor instanceof Number numero && numero.intValue() == id);
    }

    public int quantidade() {
        return contas.size();
    }

    public List<Integer> idsDasContas() {
        return contas.keySet().stream().sorted().toList();
    }

    static Map<String, Object> detalhes(Object... paresChaveValor) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        for (int i = 0; i < paresChaveValor.length; i += 2) {
            mapa.put((String) paresChaveValor[i], paresChaveValor[i + 1]);
        }
        return mapa;
    }
}
