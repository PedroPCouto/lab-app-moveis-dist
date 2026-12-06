package br.com.pucminas.iceibank.service;

import java.io.IOException;
import java.time.Duration;

import br.com.pucminas.iceibank.dto.Tpc;

public interface ClienteInterno {
    Tpc.Voto preparar(int agencia, Tpc.PedidoPreparar pedido) throws IOException;

    Tpc.RespostaDecisao decidir(int agencia, Tpc.PedidoDecisao pedido) throws IOException;

    Tpc.Status status(int agencia, String txId) throws IOException;

    Resposta<Tpc.Resultado> coordenar(int agencia, Tpc.PedidoCoordenar pedido, Duration timeout) throws IOException;

    record Resposta<T>(int status, T corpo, String erro) {
    }
}
