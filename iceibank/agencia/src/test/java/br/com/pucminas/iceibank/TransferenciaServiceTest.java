package br.com.pucminas.iceibank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;

import br.com.pucminas.iceibank.dto.MensagemCredito;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.exception.ApiException;
import br.com.pucminas.iceibank.model.Autenticacao;
import br.com.pucminas.iceibank.model.Evento;
import br.com.pucminas.iceibank.model.TipoToken;

class TransferenciaServiceTest {
    private static final Autenticacao BRUNO = new Autenticacao("bruno", "Bruno", TipoToken.CLIENTE);

    private ClusterDeTeste cluster;

    @BeforeEach
    void preparar(@TempDir Path pasta) {
        cluster = new ClusterDeTeste(pasta);
        cluster.criarConta(0, 100);
        cluster.criarConta(1, 0);
    }

    @Test
    void agenciaQueNaoEALiderEncaminhaParaALiderCoordenar() {
        var r = cluster.agencia(0).transferencias.transferir(0, 1, BigDecimal.valueOf(30), ClusterDeTeste.ANA);

        assertThat(r.coordenador()).isEqualTo(2);
        assertThat(r.idTransferencia()).isEqualTo(r.txId());
        assertThat(cluster.agencia(0).estado.coordenacoes()).isEmpty();
        assertThat(cluster.agencia(2).estado.coordenacoes()).containsKey(r.txId());
        assertThat(cluster.saldo(1)).isEqualByComparingTo("30.00");
    }

    @Test
    void lideraCoordenaSemPassarPelaRede() {
        cluster.lider = 0;

        var r = cluster.agencia(0).transferencias.transferir(0, 1, BigDecimal.valueOf(30), ClusterDeTeste.ANA);

        assertThat(r.coordenador()).isEqualTo(0);
        assertThat(cluster.agencia(0).estado.coordenacoes()).containsKey(r.txId());
    }

    @Test
    void agenciaQueNaoEALiderRecusaCoordenar() {
        assertThatThrownBy(() -> cluster.agencia(1).transferencias.coordenarAPedido(
                new Tpc.PedidoCoordenar(0, 1, BigDecimal.TEN)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void origemIgualAoDestinoEContaDeOutroUsuarioSaoRecusadas() {
        var transferencias = cluster.agencia(0).transferencias;

        assertThatThrownBy(() -> transferencias.transferir(0, 0, BigDecimal.TEN, ClusterDeTeste.ANA))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> transferencias.transferir(0, 1, BigDecimal.TEN, BRUNO))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void liderForaDoArDa503ENadaEAplicado() {
        cluster.foraDoAr.add(2);

        assertThatThrownBy(() -> cluster.agencia(0).transferencias.transferir(0, 1, BigDecimal.TEN, ClusterDeTeste.ANA))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(cluster.saldo(0)).isEqualByComparingTo("100.00");
        assertThat(cluster.agencia(0).tiposDeEvento()).contains("2PC_COORDENADOR_INDISPONIVEL");
    }

    @Test
    void creditoRemotoAplicaOValorEJuntaOVetorRecebido() {
        var agencia = cluster.agencia(0);
        boolean aplicado = agencia.transferencias.creditarRemoto(
                new MensagemCredito("t-1", 1, 0, BigDecimal.valueOf(15), new int[] {0, 4, 2}, 1));

        assertThat(aplicado).isTrue();
        assertThat(cluster.saldo(0)).isEqualByComparingTo("115.00");
        Evento credito = agencia.registro.eventos().getLast();
        assertThat(credito.tipo()).isEqualTo("TRANSFERENCIA_CREDITO_REMOTO");
        assertThat(credito.timestampVetorial()).containsExactly(2, 4, 2);
    }

    @Test
    void creditoRemotoParaContaInexistenteFicaRegistradoComoFalha() {
        var agencia = cluster.agencia(0);
        boolean aplicado = agencia.transferencias.creditarRemoto(
                new MensagemCredito("t-2", 1, 9, BigDecimal.valueOf(15), new int[] {0, 4, 0}, 1));

        assertThat(aplicado).isFalse();
        assertThat(agencia.registro.eventos().getLast().tipo()).isEqualTo("CREDITO_REMOTO_FALHOU");
        assertThat(agencia.registro.eventos().getLast().detalhes()).containsEntry("motivo", "conta nao encontrada");
    }
}
