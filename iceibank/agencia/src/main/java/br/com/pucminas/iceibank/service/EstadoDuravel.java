package br.com.pucminas.iceibank.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.model.Conta;
import br.com.pucminas.iceibank.model.Coordenacao;
import br.com.pucminas.iceibank.model.Participacao;

@Component
public class EstadoDuravel {
    private final ReentrantLock trava = new ReentrantLock();
    private final Path caminho;
    private final ObjectMapper mapper;

    private final Map<Integer, Conta> contas = new ConcurrentHashMap<>();
    private final Map<String, Coordenacao> coordenacoes = new ConcurrentHashMap<>();
    private final Map<String, Participacao> participacoes = new ConcurrentHashMap<>();

    @Autowired
    public EstadoDuravel(AgenciaConfig config, IceibankProperties propriedades, ObjectMapper mapper) {
        this(config.getIdAgencia(), Path.of(propriedades.pastaDados()), mapper);
    }

    public EstadoDuravel(int idAgencia, Path pastaDados, ObjectMapper mapper) {
        this.mapper = mapper;
        try {
            Files.createDirectories(pastaDados);
        } catch (IOException e) {
            throw new UncheckedIOException("Nao foi possivel criar " + pastaDados, e);
        }
        this.caminho = pastaDados.resolve("estado-agencia-" + idAgencia + ".json");
        carregar();
    }

    record ContaGravada(int id, String nomeAluno, String dono, BigDecimal saldo, BigDecimal reservado) {
    }

    record Arquivo(List<ContaGravada> contas, List<Coordenacao> coordenacoes, List<Participacao> participacoes) {
    }

    private void carregar() {
        if (!Files.exists(caminho)) {
            return;
        }
        try {
            Arquivo arquivo = mapper.readValue(Files.readString(caminho, StandardCharsets.UTF_8), Arquivo.class);
            if (arquivo.contas() != null) {
                arquivo.contas().forEach(c -> contas.put(c.id(),
                        new Conta(c.id(), c.nomeAluno(), c.dono(), c.saldo(), c.reservado())));
            }
            if (arquivo.coordenacoes() != null) {
                arquivo.coordenacoes().forEach(c -> coordenacoes.put(c.txId, c));
            }
            if (arquivo.participacoes() != null) {
                arquivo.participacoes().forEach(p -> participacoes.put(
                        Participacao.chave(p.txId, p.operacao.tipo()), p));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Nao foi possivel ler " + caminho, e);
        }
    }

    public void salvar() {
        comTrava(this::gravar);
    }

    private void gravar() {
        List<ContaGravada> listaContas = contas.values().stream()
                .sorted(Comparator.comparingInt(Conta::getId))
                .map(c -> new ContaGravada(c.getId(), c.getNomeAluno(), c.getDono(), c.getSaldo(), c.getReservado()))
                .toList();
        Arquivo arquivo = new Arquivo(listaContas, coordenacoesOrdenadas(), participacoesOrdenadas());
        byte[] bytes = mapper.writeValueAsString(arquivo).getBytes(StandardCharsets.UTF_8);
        Path temporario = caminho.resolveSibling(caminho.getFileName() + ".tmp");
        try (FileChannel canal = FileChannel.open(temporario, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                canal.write(buffer);
            }
            canal.force(true);
        } catch (IOException e) {
            throw new UncheckedIOException("Nao foi possivel gravar " + temporario, e);
        }
        try {
            Files.move(temporario, caminho, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Nao foi possivel renomear " + temporario + " para " + caminho, e);
        }
    }

    public <T> T comTrava(Supplier<T> acao) {
        trava.lock();
        try {
            return acao.get();
        } finally {
            trava.unlock();
        }
    }

    public void comTrava(Runnable acao) {
        trava.lock();
        try {
            acao.run();
        } finally {
            trava.unlock();
        }
    }

    public Map<Integer, Conta> contas() {
        return contas;
    }

    public Map<String, Coordenacao> coordenacoes() {
        return coordenacoes;
    }

    public Map<String, Participacao> participacoes() {
        return participacoes;
    }

    public List<Coordenacao> coordenacoesOrdenadas() {
        return coordenacoes.values().stream()
                .sorted(Comparator.comparing((Coordenacao c) -> c.criadaEm == null ? "" : c.criadaEm))
                .toList();
    }

    public List<Participacao> participacoesOrdenadas() {
        return participacoes.values().stream()
                .sorted(Comparator.comparing((Participacao p) -> p.atualizadaEm == null ? "" : p.atualizadaEm))
                .toList();
    }

    public Path getCaminho() {
        return caminho;
    }
}
