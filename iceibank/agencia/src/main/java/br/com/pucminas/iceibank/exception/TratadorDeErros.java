package br.com.pucminas.iceibank.exception;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class TratadorDeErros {
    private static final Logger log = LoggerFactory.getLogger(TratadorDeErros.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> tratarApi(ApiException e) {
        return ResponseEntity.status(e.getStatus()).body(Map.of("erro", e.getMessage()));
    }

    @ExceptionHandler(TransferenciaAbortadaException.class)
    public ResponseEntity<Map<String, Object>> tratarAbortada(TransferenciaAbortadaException e) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("erro", e.getMessage());
        corpo.put("txId", e.getResultado().txId());
        corpo.put("resultado", e.getResultado().resultado());
        corpo.put("coordenador", e.getResultado().coordenador());
        corpo.put("motivos", e.getResultado().motivos());
        return ResponseEntity.status(e.getStatus()).body(corpo);
    }

    @ExceptionHandler(ConflitoSincronizacaoException.class)
    public ResponseEntity<Map<String, Object>> tratarConflitoSincronizacao(ConflitoSincronizacaoException e) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("erro", e.getMessage());
        corpo.put("relacao", e.getRelacao());
        corpo.put("vetorConhecido", e.getVetorConhecido());
        corpo.put("vetorAtual", e.getVetorAtual());
        corpo.put("contaAtual", e.getContaAtual());
        return ResponseEntity.status(e.getStatus()).body(corpo);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> tratarValidacao(MethodArgumentNotValidException e) {
        String mensagem = e.getBindingResult().getFieldErrors().stream()
                .map(this::descrever)
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(Map.of("erro", mensagem));
    }

    private String descrever(FieldError erro) {
        return erro.getField() + " " + erro.getDefaultMessage();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> tratarCorpoInvalido(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("erro", "Corpo da requisicao ausente ou mal formado."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> tratarArgumentoInvalido(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("erro", String.valueOf(e.getMessage())));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> tratarInesperado(Exception e) {
        if (e instanceof ErrorResponse resposta) {
            HttpStatusCode codigo = resposta.getStatusCode();
            String detalhe = resposta.getBody().getDetail();
            return ResponseEntity.status(codigo).body(Map.of("erro", detalhe != null ? detalhe : e.getMessage()));
        }
        log.error("Erro inesperado", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("erro", "Erro interno da agencia: " + e.getMessage()));
    }
}
