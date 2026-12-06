package br.com.pucminas.iceibank.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import br.com.pucminas.iceibank.config.Agencias;
import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.security.TokenInternoFilter;

@Component
public class ClienteInternoHttp implements ClienteInterno {
    private final HttpClient http;
    private final Agencias agencias;
    private final ObjectMapper mapper;
    private final String token;
    private final Duration timeout;

    public ClienteInternoHttp(Agencias agencias, IceibankProperties propriedades, ObjectMapper mapper) {
        this.agencias = agencias;
        this.mapper = mapper;
        this.token = propriedades.tokenInterno();
        this.timeout = propriedades.tpc().timeoutVoto();
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public Tpc.Voto preparar(int agencia, Tpc.PedidoPreparar pedido) throws IOException {
        return exigirSucesso(enviar("POST", agencia, "/2pc/preparar", pedido, timeout), Tpc.Voto.class);
    }

    @Override
    public Tpc.RespostaDecisao decidir(int agencia, Tpc.PedidoDecisao pedido) throws IOException {
        return exigirSucesso(enviar("POST", agencia, "/2pc/decidir", pedido, timeout), Tpc.RespostaDecisao.class);
    }

    @Override
    public Tpc.Status status(int agencia, String txId) throws IOException {
        return exigirSucesso(enviar("GET", agencia, "/2pc/status/" + txId, null, timeout), Tpc.Status.class);
    }

    @Override
    public Resposta<Tpc.Resultado> coordenar(int agencia, Tpc.PedidoCoordenar pedido, Duration limite)
            throws IOException {
        HttpResponse<String> resposta = enviar("POST", agencia, "/2pc/coordenar", pedido, limite);
        int codigo = resposta.statusCode();
        if (codigo == 200 || codigo == 422) {
            return new Resposta<>(codigo, mapper.readValue(resposta.body(), Tpc.Resultado.class), null);
        }
        return new Resposta<>(codigo, null, erroDe(resposta.body()));
    }

    private HttpResponse<String> enviar(String metodo, int agencia, String caminho, Object corpo, Duration limite)
            throws IOException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(URI.create(agencias.url(agencia) + caminho))
                .timeout(limite)
                .header(TokenInternoFilter.CABECALHO, token);
        if (corpo == null) {
            construtor.GET();
        } else {
            construtor.header("Content-Type", "application/json")
                    .method(metodo, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(corpo)));
        }
        try {
            return http.send(construtor.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException interrompido) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompido", interrompido);
        }
    }

    private <T> T exigirSucesso(HttpResponse<String> resposta, Class<T> tipo) throws IOException {
        if (resposta.statusCode() / 100 != 2) {
            throw new IOException("HTTP " + resposta.statusCode() + ": " + erroDe(resposta.body()));
        }
        return mapper.readValue(resposta.body(), tipo);
    }

    private String erroDe(String corpo) {
        try {
            Object erro = mapper.readValue(corpo, Map.class).get("erro");
            return erro == null ? corpo : erro.toString();
        } catch (RuntimeException e) {
            return corpo;
        }
    }
}
