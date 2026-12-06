package br.com.pucminas.iceibank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.dto.TransferenciaResponse;
import br.com.pucminas.iceibank.exception.ApiException;
import br.com.pucminas.iceibank.exception.TransferenciaAbortadaException;
import br.com.pucminas.iceibank.model.Coordenacao;
import br.com.pucminas.iceibank.model.Participacao;
import br.com.pucminas.iceibank.service.Falhas;

class DoisFasesTest {
    private static final BigDecimal SOMA_INICIAL = new BigDecimal("1600.00");

    private ClusterDeTeste cluster;

    @BeforeEach
    void preparar(@TempDir Path pasta) {
        cluster = new ClusterDeTeste(pasta);
        cluster.criarConta(0, 1000);
        cluster.criarConta(1, 500);
        cluster.criarConta(2, 100);
    }

    private TransferenciaResponse transferir(int origem, int destino, int valor) {
        return cluster.agencia(origem % 3).transferencias.transferir(origem, destino, BigDecimal.valueOf(valor),
                ClusterDeTeste.ANA);
    }

    private void invarianteRespeitado() {
        assertThat(cluster.somaDosSaldos()).isEqualByComparingTo(SOMA_INICIAL);
        assertThat(cluster.somaDasReservas()).isEqualByComparingTo("0");
    }

    @Test
    void commitEntreAgenciasAplicaDebitoECreditoEConcluiATransacao() {
        TransferenciaResponse r = transferir(0, 1, 100);

        assertThat(r.resultado()).isEqualTo("COMMIT");
        assertThat(r.coordenador()).isEqualTo(2);
        assertThat(r.escopo()).isEqualTo("ENTRE_AGENCIAS");
        assertThat(r.saldoOrigem()).isEqualByComparingTo("900.00");
        assertThat(cluster.saldo(1)).isEqualByComparingTo("600.00");
        Coordenacao coord = cluster.agencia(2).estado.coordenacoes().get(r.txId());
        assertThat(coord.estado).isEqualTo(Coordenacao.CONCLUIDA);
        assertThat(cluster.agencia(0).estado.participacoes().get(r.txId() + ":DEBITO").estado)
                .isEqualTo(Participacao.COMMITADO);
        assertThat(cluster.agencia(2).tiposDeEvento())
                .containsSubsequence("2PC_INICIO", "2PC_PREPARAR_ENVIADO", "2PC_DECISAO_COMMIT",
                        "2PC_DECISAO_ENVIADA", "2PC_CONCLUIDA");
        assertThat(cluster.agencia(2).publicadas).extracting(c -> c.txId).containsExactly(r.txId());
        invarianteRespeitado();
    }

    @Test
    void saldoInsuficienteAbortaSemEfeitoResidual() {
        assertThatThrownBy(() -> transferir(2, 0, 150))
                .isInstanceOfSatisfying(TransferenciaAbortadaException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(422);
                    assertThat(e.getResultado().resultado()).isEqualTo("ABORT");
                    assertThat(e.getResultado().motivos()).containsExactly("Saldo insuficiente.");
                });
        assertThat(cluster.saldo(2)).isEqualByComparingTo("100.00");
        assertThat(cluster.saldo(0)).isEqualByComparingTo("1000.00");
        assertThat(cluster.agencia(0).tiposDeEvento()).contains("2PC_ABORT_APLICADO");
        invarianteRespeitado();
    }

    @Test
    void destinoInexistenteAbortaENaoDebitaComoAcontecianoSprint2() {
        assertThatThrownBy(() -> transferir(1, 99, 50))
                .isInstanceOfSatisfying(TransferenciaAbortadaException.class,
                        e -> assertThat(e.getResultado().motivos()).anyMatch(m -> m.contains("nao encontrada")));
        assertThat(cluster.saldo(1)).isEqualByComparingTo("500.00");
        invarianteRespeitado();
    }

    @Test
    void mesmaAgenciaParticipaDuasVezesDaMesmaTransacao() {
        cluster.criarConta(3, 0);
        cluster.lider = 0;

        TransferenciaResponse r = transferir(0, 3, 40);

        assertThat(r.escopo()).isEqualTo("LOCAL");
        assertThat(cluster.saldo(3)).isEqualByComparingTo("40.00");
        assertThat(cluster.agencia(0).estado.participacoes()).containsKeys(r.txId() + ":DEBITO", r.txId() + ":CREDITO");
    }

    @Test
    void prepararEDecidirSaoIdempotentes() {
        var participante = cluster.agencia(0).participante;
        var operacao = new Tpc.Operacao(Tpc.DEBITO, 0, BigDecimal.valueOf(100));
        var pedido = new Tpc.PedidoPreparar("teste-1", operacao, 2, null);

        assertThat(participante.preparar(pedido).voto()).isEqualTo("SIM");
        assertThat(participante.preparar(pedido).voto()).isEqualTo("SIM");
        assertThat(cluster.reservado(0)).isEqualByComparingTo("100.00");

        participante.decidir(new Tpc.PedidoDecisao("teste-1", Tpc.COMMIT, null));
        participante.decidir(new Tpc.PedidoDecisao("teste-1", Tpc.COMMIT, null));
        assertThat(cluster.saldo(0)).isEqualByComparingTo("900.00");
        assertThat(cluster.reservado(0)).isEqualByComparingTo("0");
    }

    @Test
    void reservaImpedeQueDuasTransferenciasGastemOMesmoDinheiro() {
        var participante = cluster.agencia(2).participante;
        var debito = new Tpc.Operacao(Tpc.DEBITO, 2, BigDecimal.valueOf(80));

        assertThat(participante.preparar(new Tpc.PedidoPreparar("a", debito, 2, null)).voto()).isEqualTo("SIM");
        assertThat(participante.preparar(new Tpc.PedidoPreparar("b", debito, 2, null)).voto()).isEqualTo("NAO");
        assertThatThrownBy(() -> cluster.agencia(2).contas.sacar(2, BigDecimal.valueOf(50), ClusterDeTeste.ANA))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(422));
    }

    @Test
    void decisaoCommitParaTransacaoDesconhecidaEhRecusadaEAbortEhAceito() {
        var participante = cluster.agencia(1).participante;

        assertThat(participante.decidir(new Tpc.PedidoDecisao("nunca-vi", Tpc.COMMIT, null)).erro()).isNotNull();
        assertThat(participante.decidir(new Tpc.PedidoDecisao("nunca-vi", Tpc.ABORT, null)).ok()).isTrue();
        assertThat(cluster.agencia(2).coordenador.statusDe("nunca-vi").decisao()).isEqualTo("ABORT");
    }

    @Test
    void cenario1ParticipanteForaDoArNaFase1AbortaPorTimeoutELiberaAReserva() {
        cluster.foraDoAr.add(1);

        assertThatThrownBy(() -> transferir(0, 1, 100))
                .isInstanceOfSatisfying(TransferenciaAbortadaException.class,
                        e -> assertThat(e.getResultado().motivos()).anyMatch(m -> m.contains("nao respondeu")));
        assertThat(cluster.reservado(0)).isEqualByComparingTo("0");
        assertThat(cluster.agencia(2).tiposDeEvento()).contains("2PC_VOTO_TIMEOUT");

        cluster.foraDoAr.remove(1);
        cluster.agencia(2).coordenador.reentregarPendentes();
        invarianteRespeitado();
    }

    @Test
    void cenario2ParticipanteCaiDepoisDeVotarEDescobreOAbortAoVoltar() {
        cluster.reiniciar(0, Falhas.PARTICIPANTE_APOS_VOTAR);

        Tpc.Resultado resultado = cluster.agencia(2).coordenador.coordenar(0, 1, BigDecimal.valueOf(100));
        assertThat(resultado.resultado()).isEqualTo("ABORT");

        var voltou = cluster.reiniciar(0, Falhas.PARTICIPANTE_APOS_VOTAR);
        assertThat(cluster.reservado(0)).isEqualByComparingTo("100.00");
        voltou.participante.resolverEmDuvida();

        assertThat(voltou.tiposDeEvento()).contains("2PC_RESOLVIDA_POR_CONSULTA", "2PC_ABORT_APLICADO");
        assertThat(Files.exists(voltou.pasta.resolve("falha-0-participante-apos-votar.consumida"))).isTrue();
        invarianteRespeitado();
    }

    @Test
    void cenarios3e5CoordenadorCaiAntesDeDecidirBloqueiaEAbortoPresumidoLibera() {
        cluster.reiniciar(2, Falhas.COORDENADOR_ANTES_DE_DECIDIR);

        assertThatThrownBy(() -> transferir(0, 1, 100))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(503));
        assertThat(cluster.reservado(0)).isEqualByComparingTo("100.00");

        cluster.agencia(0).participante.resolverEmDuvida();
        assertThat(cluster.agencia(0).tiposDeEvento()).contains("2PC_BLOQUEADA_AGUARDANDO_COORDENADOR");
        assertThatThrownBy(() -> cluster.agencia(0).contas.sacar(0, BigDecimal.valueOf(950), ClusterDeTeste.ANA))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(422));

        var lider = cluster.reiniciar(2, Falhas.COORDENADOR_ANTES_DE_DECIDIR);
        assertThat(lider.tiposDeEvento()).contains("2PC_ABORTO_PRESUMIDO");
        cluster.agencia(0).participante.resolverEmDuvida();
        cluster.agencia(1).participante.resolverEmDuvida();

        assertThat(cluster.saldo(0)).isEqualByComparingTo("1000.00");
        invarianteRespeitado();
    }

    @Test
    void cenario4CoordenadorCaiDepoisDeDecidirECompletaOCommitAoVoltar() {
        cluster.reiniciar(2, Falhas.COORDENADOR_APOS_DECIDIR);

        assertThatThrownBy(() -> transferir(0, 1, 100))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(503));
        assertThat(cluster.saldo(1)).isEqualByComparingTo("500.00");

        var lider = cluster.reiniciar(2, Falhas.COORDENADOR_APOS_DECIDIR);
        lider.coordenador.reentregarPendentes();

        assertThat(cluster.saldo(0)).isEqualByComparingTo("900.00");
        assertThat(cluster.saldo(1)).isEqualByComparingTo("600.00");
        assertThat(lider.estado.coordenacoes().values()).extracting(c -> c.estado).containsExactly(Coordenacao.CONCLUIDA);
        invarianteRespeitado();
    }

    @Test
    void participanteQueCaiAntesDeAplicarRecebeADecisaoNaReentrega() {
        cluster.reiniciar(1, Falhas.PARTICIPANTE_ANTES_DE_APLICAR);

        TransferenciaResponse r = transferir(0, 1, 100);
        assertThat(r.pendentesDeConfirmacao()).containsExactly(1);

        cluster.reiniciar(1, Falhas.PARTICIPANTE_ANTES_DE_APLICAR);
        cluster.agencia(2).coordenador.reentregarPendentes();

        assertThat(cluster.saldo(1)).isEqualByComparingTo("600.00");
        invarianteRespeitado();
    }

    @Test
    void estadoSobreviveAoReinicioSemArquivoTemporarioParaTras() {
        transferir(0, 1, 100);

        var voltou = cluster.reiniciar(0, "");

        assertThat(voltou.contas.buscar(0).getSaldo()).isEqualByComparingTo("900.00");
        assertThat(voltou.estado.participacoes()).hasSize(1);
        assertThat(Files.exists(voltou.estado.getCaminho())).isTrue();
        assertThat(Files.exists(voltou.estado.getCaminho().resolveSibling("estado-agencia-0.json.tmp"))).isFalse();
    }

    @Test
    void semLiderNadaEAplicado() {
        cluster.lider = null;

        assertThatThrownBy(() -> transferir(0, 1, 100))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(503));
        invarianteRespeitado();
    }
}
