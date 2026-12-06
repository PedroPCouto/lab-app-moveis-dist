package br.com.pucminas.iceibank.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class Conta {
    private final int id;
    private final String nomeAluno;
    private final String dono;
    private BigDecimal saldo;
    private BigDecimal reservado;

    public Conta(int id, String nomeAluno, String dono, BigDecimal saldoInicial) {
        this(id, nomeAluno, dono, saldoInicial, BigDecimal.ZERO);
    }

    public Conta(int id, String nomeAluno, String dono, BigDecimal saldo, BigDecimal reservado) {
        this.id = id;
        this.nomeAluno = nomeAluno;
        this.dono = dono;
        this.saldo = normalizar(saldo == null ? BigDecimal.ZERO : saldo);
        this.reservado = normalizar(reservado == null ? BigDecimal.ZERO : reservado);
    }

    public static BigDecimal normalizar(BigDecimal valor) {
        return valor.setScale(2, RoundingMode.HALF_UP);
    }

    public int getId() {
        return id;
    }

    public String getNomeAluno() {
        return nomeAluno;
    }

    public String getDono() {
        return dono;
    }

    public BigDecimal getSaldo() {
        return saldo;
    }

    public BigDecimal getReservado() {
        return reservado;
    }

    public BigDecimal getDisponivel() {
        return normalizar(saldo.subtract(reservado));
    }

    public void creditar(BigDecimal valor) {
        this.saldo = normalizar(this.saldo.add(valor));
    }

    public void debitar(BigDecimal valor) {
        this.saldo = normalizar(this.saldo.subtract(valor));
    }

    public void reservar(BigDecimal valor) {
        this.reservado = normalizar(this.reservado.add(valor));
    }

    public void liberar(BigDecimal valor) {
        this.reservado = normalizar(this.reservado.subtract(valor));
    }

    public boolean temSaldo(BigDecimal valor) {
        return getDisponivel().compareTo(valor) >= 0;
    }
}
