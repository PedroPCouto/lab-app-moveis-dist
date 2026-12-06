package br.com.pucminas.iceibank.service;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.model.Coordenacao;
import jakarta.annotation.PreDestroy;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.SnsClientBuilder;
import software.amazon.awssdk.services.sns.model.PublishRequest;

@Component
public class EventosNuvem {
    private final int idAgencia;
    private final String topico;
    private final SnsClient sns;
    private final RelogioVetorial relogio;
    private final RegistroEventos registro;
    private final ObjectMapper mapper;
    private final ExecutorService envios = Executors.newVirtualThreadPerTaskExecutor();

    public EventosNuvem(AgenciaConfig config, RelogioVetorial relogio, RegistroEventos registro, ObjectMapper mapper,
                        @Value("${iceibank.nuvem.sns-topic-arn:}") String topico,
                        @Value("${iceibank.nuvem.endpoint:}") String endpoint,
                        @Value("${iceibank.nuvem.regiao:us-east-1}") String regiao,
                        @Value("${iceibank.nuvem.timeout:2s}") Duration timeout) {
        this.idAgencia = config.getIdAgencia();
        this.relogio = relogio;
        this.registro = registro;
        this.mapper = mapper;
        this.topico = topico == null ? "" : topico.trim();
        this.sns = this.topico.isEmpty() ? null : criarCliente(endpoint, regiao, timeout);
    }

    private static SnsClient criarCliente(String endpoint, String regiao, Duration timeout) {
        SnsClientBuilder construtor = SnsClient.builder()
                .region(Region.of(regiao))
                .credentialsProvider(DefaultCredentialsProvider.builder().build())
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(timeout)
                        .socketTimeout(timeout))
                .overrideConfiguration(c -> c.apiCallTimeout(timeout).apiCallAttemptTimeout(timeout)
                        .retryStrategy(r -> r.maxAttempts(1)));
        if (endpoint != null && !endpoint.isBlank()) {
            construtor.endpointOverride(URI.create(endpoint.trim()));
        }
        return construtor.build();
    }

    public boolean ativo() {
        return sns != null;
    }

    public void publicarDecisao(Coordenacao coord) {
        if (sns == null) {
            return;
        }
        Map<String, Object> evento = new LinkedHashMap<>();
        evento.put("txId", coord.txId);
        evento.put("resultado", coord.decisao);
        evento.put("idOrigem", coord.idOrigem);
        evento.put("idDestino", coord.idDestino);
        evento.put("valor", coord.valor);
        evento.put("coordenador", idAgencia);
        evento.put("decididaEm", Instant.now().toString());
        String mensagem = mapper.writeValueAsString(evento);
        envios.submit(() -> publicar(coord.txId, mensagem));
    }

    private void publicar(String txId, String mensagem) {
        try {
            sns.publish(PublishRequest.builder().topicArn(topico).message(mensagem).build());
            registro.registrar("NUVEM_EVENTO_PUBLICADO", relogio.eventoLocal(),
                    ContaService.detalhes("txId", txId, "topico", topico));
        } catch (RuntimeException erro) {
            registro.registrar("NUVEM_PUBLICACAO_FALHOU", relogio.eventoLocal(),
                    ContaService.detalhes("txId", txId, "erro", erro.getClass().getSimpleName()));
        }
    }

    @PreDestroy
    public void encerrar() {
        envios.shutdown();
        if (sns != null) {
            sns.close();
        }
    }
}
