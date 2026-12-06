package br.com.pucminas.iceibank.dto;

import java.math.BigDecimal;
import java.util.List;

public final class Tpc {
    public static final String DEBITO = "DEBITO";
    public static final String CREDITO = "CREDITO";
    public static final String SIM = "SIM";
    public static final String NAO = "NAO";
    public static final String COMMIT = "COMMIT";
    public static final String ABORT = "ABORT";
    public static final String EM_ANDAMENTO = "EM_ANDAMENTO";

    private Tpc() {
    }

    public record Operacao(String tipo, int idConta, BigDecimal valor) {
    }

    public record PedidoPreparar(String txId, Operacao operacao, int coordenador, int[] vetorEnvio) {
    }

    public record Voto(String voto, String motivo, int[] vetorEnvio) {
    }

    public record PedidoDecisao(String txId, String decisao, int[] vetorEnvio) {
    }

    public record RespostaDecisao(Boolean ok, String erro, int[] vetorEnvio) {
    }

    public record Status(String decisao, String observacao) {
    }

    public record PedidoCoordenar(int idOrigem, int idDestino, BigDecimal valor) {
    }

    public record Resultado(String txId, String resultado, int coordenador, List<String> motivos,
                            List<Integer> pendentesDeConfirmacao) {
        public boolean commit() {
            return COMMIT.equals(resultado);
        }
    }
}
