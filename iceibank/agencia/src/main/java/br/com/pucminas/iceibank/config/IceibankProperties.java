package br.com.pucminas.iceibank.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "iceibank")
public record IceibankProperties(
        @DefaultValue("0") int offset,
        @DefaultValue("0") int agenciaId,
        @DefaultValue("data") String pastaDados,
        @DefaultValue Jwt jwt,
        @DefaultValue List<UsuarioProps> usuarios,
        @DefaultValue("") String tokenInterno,
        @DefaultValue("") String falha2pc,
        @DefaultValue Tpc tpc) {
    public static final String SEGREDO_PADRAO = "iceibank-sprint1-chave-de-laboratorio-nao-use-em-producao";

    @ConstructorBinding
    public IceibankProperties {
    }

    public IceibankProperties(int offset, int agenciaId, String pastaDados, Jwt jwt, List<UsuarioProps> usuarios) {
        this(offset, agenciaId, pastaDados, jwt, usuarios, "", "", Tpc.padrao());
    }

    public record Jwt(
            @DefaultValue(SEGREDO_PADRAO) String segredo,
            @DefaultValue("30m") Duration expiracao) {
    }

    public record UsuarioProps(String usuario, String nome, String senhaHash) {
    }

    public record Tpc(
            @DefaultValue("2s") Duration timeoutVoto,
            @DefaultValue("3s") Duration intervaloReentrega,
            @DefaultValue("3s") Duration intervaloResolucao,
            @DefaultValue("15s") Duration timeoutCoordenar) {
        public static Tpc padrao() {
            return new Tpc(Duration.ofSeconds(2), Duration.ofSeconds(3), Duration.ofSeconds(3), Duration.ofSeconds(15));
        }
    }
}
