package br.com.pucminas.iceibank.model;

import br.com.pucminas.iceibank.dto.Tpc;

public class Participacao {
    public static final String PREPARADO = "PREPARADO";
    public static final String COMMITADO = "COMMITADO";
    public static final String ABORTADO = "ABORTADO";

    public String txId;
    public int coordenador;
    public Tpc.Operacao operacao;
    public String estado;
    public String motivo;
    public String atualizadaEm;

    public Participacao() {
    }

    public Participacao(String txId, int coordenador, Tpc.Operacao operacao, String estado, String motivo) {
        this.txId = txId;
        this.coordenador = coordenador;
        this.operacao = operacao;
        this.estado = estado;
        this.motivo = motivo;
        this.atualizadaEm = java.time.Instant.now().toString();
    }

    public static String chave(String txId, String tipo) {
        return txId + ":" + tipo;
    }
}
