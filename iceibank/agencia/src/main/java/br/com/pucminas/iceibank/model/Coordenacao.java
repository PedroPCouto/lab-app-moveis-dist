package br.com.pucminas.iceibank.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import br.com.pucminas.iceibank.dto.Tpc;

public class Coordenacao {
    public static final String PREPARANDO = "PREPARANDO";
    public static final String DECIDIDA = "DECIDIDA";
    public static final String CONCLUIDA = "CONCLUIDA";

    public String txId;
    public String estado;
    public String decisao;
    public int idOrigem;
    public int idDestino;
    public BigDecimal valor;
    public String criadaEm;
    public List<ParticipanteTx> participantes = new ArrayList<>();

    public Coordenacao() {
    }

    public static class ParticipanteTx {
        public int agencia;
        public Tpc.Operacao operacao;
        public String voto;
        public String motivo;
        public boolean confirmou;

        public ParticipanteTx() {
        }

        public ParticipanteTx(int agencia, Tpc.Operacao operacao) {
            this.agencia = agencia;
            this.operacao = operacao;
        }
    }
}
