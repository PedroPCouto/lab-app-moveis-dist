package br.com.pucminas.iceibank.exception;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String mensagem) {
        super(mensagem);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public static ApiException naoEncontrado(String mensagem) {
        return new ApiException(HttpStatus.NOT_FOUND, mensagem);
    }

    public static ApiException requisicaoInvalida(String mensagem) {
        return new ApiException(HttpStatus.BAD_REQUEST, mensagem);
    }

    public static ApiException conflito(String mensagem) {
        return new ApiException(HttpStatus.CONFLICT, mensagem);
    }

    public static ApiException naoAutenticado(String mensagem) {
        return new ApiException(HttpStatus.UNAUTHORIZED, mensagem);
    }

    public static ApiException proibido(String mensagem) {
        return new ApiException(HttpStatus.FORBIDDEN, mensagem);
    }

    public static ApiException naoProcessavel(String mensagem) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, mensagem);
    }

    public static ApiException indisponivel(String mensagem) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, mensagem);
    }

    public static ApiException mensageriaIndisponivel(String mensagem) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, mensagem);
    }
}
