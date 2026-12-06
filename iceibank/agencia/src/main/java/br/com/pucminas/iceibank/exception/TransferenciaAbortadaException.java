package br.com.pucminas.iceibank.exception;

import org.springframework.http.HttpStatus;

import br.com.pucminas.iceibank.dto.Tpc;

public class TransferenciaAbortadaException extends ApiException {
    private final Tpc.Resultado resultado;

    public TransferenciaAbortadaException(Tpc.Resultado resultado) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, "Transferencia abortada (2PC): "
                + (resultado.motivos().isEmpty() ? "algum participante votou NAO." : String.join(" ", resultado.motivos())));
        this.resultado = resultado;
    }

    public Tpc.Resultado getResultado() {
        return resultado;
    }
}
