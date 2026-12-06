package br.com.pucminas.iceibank;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.model.Autenticacao;
import br.com.pucminas.iceibank.model.Coordenacao;
import br.com.pucminas.iceibank.model.TipoToken;
import br.com.pucminas.iceibank.service.BullyService;
import br.com.pucminas.iceibank.service.ClienteInterno;
import br.com.pucminas.iceibank.service.ContaService;
import br.com.pucminas.iceibank.service.Coordenador;
import br.com.pucminas.iceibank.service.EstadoDuravel;
import br.com.pucminas.iceibank.service.Falhas;
import br.com.pucminas.iceibank.service.Mensageria;
import br.com.pucminas.iceibank.service.Participante;
import br.com.pucminas.iceibank.service.RegistroEventos;
import br.com.pucminas.iceibank.service.RelogioVetorial;
import br.com.pucminas.iceibank.service.TransferenciaService;
import tools.jackson.databind.json.JsonMapper;

class ClusterDeTeste implements ClienteInterno {
    static final Autenticacao ANA = new Autenticacao("ana", "Ana", TipoToken.CLIENTE);

    static class QuedaSimulada extends RuntimeException {
        QuedaSimulada() {
            super("queda simulada");
        }
    }

    class Agencia {
        final int id;
        final Path pasta;
        final EstadoDuravel estado;
        final RelogioVetorial relogio;
        final RegistroEventos registro;
        final ContaService contas;
        final Participante participante;
        final Coordenador coordenador;
        final TransferenciaService transferencias;
        final List<Coordenacao> publicadas = new CopyOnWriteArrayList<>();

        Agencia(int id, String falha) {
            this.id = id;
            this.pasta = base.resolve("agencia-" + id);
            var mapper = JsonMapper.builder().build();
            var propriedades = new IceibankProperties(0, id, pasta.toString(), null, List.of());
            AgenciaConfig config = new AgenciaConfig(propriedades);
            try {
                registro = new RegistroEventos("agencia-" + id, pasta, mapper);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            estado = new EstadoDuravel(id, pasta, mapper);
            relogio = new RelogioVetorial(id, AgenciaConfig.NUMERO_AGENCIAS);
            Falhas falhas = new Falhas(falha, id, pasta, () -> {
                throw new QuedaSimulada();
            });
            contas = new ContaService(config, relogio, registro, estado);
            participante = new Participante(estado, relogio, registro, ClusterDeTeste.this, falhas, propriedades);
            coordenador = new Coordenador(id, estado, relogio, registro, ClusterDeTeste.this, falhas,
                    publicadas::add, 3000);
            coordenador.recuperar();
            BullyService bully = mock(BullyService.class);
            when(bully.liderOuNulo()).thenAnswer(invocacao -> lider);
            transferencias = new TransferenciaService(contas, config, relogio, registro, mock(Mensageria.class),
                    bully, coordenador, ClusterDeTeste.this, propriedades);
        }

        List<String> tiposDeEvento() {
            return registro.eventos().stream().map(e -> e.tipo()).toList();
        }
    }

    final Path base;
    final Agencia[] agencias = new Agencia[AgenciaConfig.NUMERO_AGENCIAS];
    final Set<Integer> foraDoAr = ConcurrentHashMap.newKeySet();
    volatile Integer lider = 2;

    ClusterDeTeste(Path base) {
        this.base = base;
        for (int id = 0; id < agencias.length; id++) {
            agencias[id] = new Agencia(id, "");
        }
    }

    Agencia agencia(int id) {
        return agencias[id];
    }

    Agencia reiniciar(int id, String falha) {
        foraDoAr.remove(id);
        agencias[id] = new Agencia(id, falha);
        return agencias[id];
    }

    void criarConta(int id, int saldo) {
        agencias[AgenciaConfig.agenciaResponsavel(id)].contas.criar(id, "Conta " + id, BigDecimal.valueOf(saldo), ANA);
    }

    BigDecimal saldo(int id) {
        return agencias[AgenciaConfig.agenciaResponsavel(id)].contas.buscar(id).getSaldo();
    }

    BigDecimal reservado(int id) {
        return agencias[AgenciaConfig.agenciaResponsavel(id)].contas.buscar(id).getReservado();
    }

    BigDecimal somaDosSaldos() {
        BigDecimal soma = BigDecimal.ZERO;
        for (Agencia a : agencias) {
            for (var conta : a.estado.contas().values()) {
                soma = soma.add(conta.getSaldo());
            }
        }
        return soma;
    }

    BigDecimal somaDasReservas() {
        BigDecimal soma = BigDecimal.ZERO;
        for (Agencia a : agencias) {
            for (var conta : a.estado.contas().values()) {
                soma = soma.add(conta.getReservado());
            }
        }
        return soma;
    }

    private <T> T chamar(int agencia, Supplier<T> chamada) throws IOException {
        if (foraDoAr.contains(agencia)) {
            throw new IOException("Connection refused: agencia " + agencia);
        }
        try {
            return chamada.get();
        } catch (QuedaSimulada queda) {
            foraDoAr.add(agencia);
            throw new IOException("agencia " + agencia + " caiu durante a requisicao");
        }
    }

    @Override
    public Tpc.Voto preparar(int agencia, Tpc.PedidoPreparar pedido) throws IOException {
        return chamar(agencia, () -> agencias[agencia].participante.preparar(pedido));
    }

    @Override
    public Tpc.RespostaDecisao decidir(int agencia, Tpc.PedidoDecisao pedido) throws IOException {
        Tpc.RespostaDecisao resposta = chamar(agencia, () -> agencias[agencia].participante.decidir(pedido));
        if (resposta.erro() != null) {
            throw new IOException("HTTP 409: " + resposta.erro());
        }
        return resposta;
    }

    @Override
    public Tpc.Status status(int agencia, String txId) throws IOException {
        return chamar(agencia, () -> agencias[agencia].coordenador.statusDe(txId));
    }

    @Override
    public Resposta<Tpc.Resultado> coordenar(int agencia, Tpc.PedidoCoordenar pedido, Duration timeout)
            throws IOException {
        Tpc.Resultado resultado = chamar(agencia, () -> agencias[agencia].transferencias.coordenarAPedido(pedido));
        return new Resposta<>(resultado.commit() ? 200 : 422, resultado, null);
    }
}
