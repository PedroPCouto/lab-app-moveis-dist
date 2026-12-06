package br.com.pucminas.iceibank.service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.config.IceibankProperties;

@Component
public class Falhas {
    public static final String PARTICIPANTE_APOS_VOTAR = "participante-apos-votar";
    public static final String PARTICIPANTE_ANTES_DE_APLICAR = "participante-antes-de-aplicar";
    public static final String COORDENADOR_ANTES_DE_DECIDIR = "coordenador-antes-de-decidir";
    public static final String COORDENADOR_APOS_DECIDIR = "coordenador-apos-decidir";

    private final String pontoAtivo;
    private final int idAgencia;
    private final Path pastaDados;
    private final Runnable derrubar;

    @Autowired
    public Falhas(AgenciaConfig config, IceibankProperties propriedades) {
        this(propriedades.falha2pc(), config.getIdAgencia(), Path.of(propriedades.pastaDados()),
                () -> Runtime.getRuntime().halt(1));
    }

    public Falhas(String pontoAtivo, int idAgencia, Path pastaDados, Runnable derrubar) {
        this.pontoAtivo = pontoAtivo == null ? "" : pontoAtivo.trim();
        this.idAgencia = idAgencia;
        this.pastaDados = pastaDados;
        this.derrubar = derrubar;
    }

    public static Falhas desligadas() {
        return new Falhas("", 0, Path.of("."), () -> {
        });
    }

    public void falhar(String ponto) {
        if (!pontoAtivo.equals(ponto)) {
            return;
        }
        Path marcador = pastaDados.resolve("falha-" + idAgencia + "-" + ponto + ".consumida");
        if (Files.exists(marcador)) {
            return;
        }
        try {
            Files.createDirectories(pastaDados);
            try (FileChannel canal = FileChannel.open(marcador, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                canal.write(StandardCharsets.UTF_8.encode(Instant.now().toString()));
                canal.force(true);
            }
        } catch (IOException e) {
            System.err.println("[FALHA INJETADA] nao foi possivel gravar o marcador " + marcador + ": " + e);
        }
        System.err.println("[FALHA INJETADA] " + ponto + ": derrubando a agencia " + idAgencia + " agora");
        System.err.flush();
        derrubar.run();
    }

    public String getPontoAtivo() {
        return pontoAtivo;
    }
}
