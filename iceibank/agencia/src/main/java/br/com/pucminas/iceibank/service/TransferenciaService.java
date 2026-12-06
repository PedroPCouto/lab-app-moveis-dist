package br.com.pucminas.iceibank.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.config.IceibankProperties;
import br.com.pucminas.iceibank.config.MensageriaConfig;
import br.com.pucminas.iceibank.dto.MensagemCredito;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.dto.TransferenciaResponse;
import br.com.pucminas.iceibank.exception.ApiException;
import br.com.pucminas.iceibank.exception.TransferenciaAbortadaException;
import br.com.pucminas.iceibank.model.Autenticacao;
import br.com.pucminas.iceibank.model.Conta;

@Service
public class TransferenciaService {
    private final ContaService contaService;
    private final AgenciaConfig config;
    private final RelogioVetorial relogio;
    private final RegistroEventos registro;
    private final Mensageria mensageria;
    private final BullyService bully;
    private final Coordenador coordenador;
    private final ClienteInterno cliente;
    private final Duration timeoutCoordenar;

    public TransferenciaService(ContaService contaService, AgenciaConfig config, RelogioVetorial relogio,
                                RegistroEventos registro, Mensageria mensageria, BullyService bully,
                                Coordenador coordenador, ClienteInterno cliente, IceibankProperties propriedades) {
        this.contaService = contaService;
        this.config = config;
        this.relogio = relogio;
        this.registro = registro;
        this.mensageria = mensageria;
        this.bully = bully;
        this.coordenador = coordenador;
        this.cliente = cliente;
        this.timeoutCoordenar = propriedades.tpc().timeoutCoordenar();
    }

    public TransferenciaResponse transferir(int idOrigem, int idDestino, BigDecimal valor, Autenticacao auth) {
        return transferir(idOrigem, idDestino, valor, auth, null);
    }

    public TransferenciaResponse transferir(int idOrigem, int idDestino, BigDecimal valor, Autenticacao auth,
                                            int[] vetorConhecido) {
        if (idOrigem == idDestino) {
            throw ApiException.requisicaoInvalida("Conta de origem e destino sao a mesma.");
        }
        Conta contaOrigem = contaService.buscarDoUsuario(idOrigem, auth);
        if (vetorConhecido != null) {
            aceitarOperacaoOffline(contaOrigem, idDestino, valor, vetorConhecido);
        }

        Integer lider = bully.liderOuNulo();
        if (lider == null) {
            throw ApiException.indisponivel("Sem lider eleito no momento. Nada foi aplicado; tente novamente.");
        }

        Tpc.Resultado resultado = lider == config.getIdAgencia()
                ? coordenador.coordenar(idOrigem, idDestino, valor)
                : pedirParaALider(lider, idOrigem, idDestino, valor);

        if (!resultado.commit()) {
            throw new TransferenciaAbortadaException(resultado);
        }

        int agenciaDestino = AgenciaConfig.agenciaResponsavel(idDestino);
        boolean mesmaAgencia = agenciaDestino == config.getIdAgencia();
        String mensagem = "Transferencia concluida por 2PC (coordenada pela agencia " + resultado.coordenador()
                + (mesmaAgencia ? ", contas na mesma agencia)." : ", agencia " + config.getIdAgencia()
                + " -> agencia " + agenciaDestino + ").");
        if (!resultado.pendentesDeConfirmacao().isEmpty()) {
            mensagem += " Decisao ainda sendo entregue as agencias " + resultado.pendentesDeConfirmacao() + ".";
        }
        return new TransferenciaResponse(mensagem, mesmaAgencia ? "LOCAL" : "ENTRE_AGENCIAS",
                idOrigem, idDestino, valor, contaOrigem.getSaldo(), agenciaDestino, relogio.valorAtual(),
                resultado.txId(), resultado.txId(), resultado.resultado(), resultado.coordenador(),
                resultado.pendentesDeConfirmacao());
    }

    private void aceitarOperacaoOffline(Conta contaOrigem, int idDestino, BigDecimal valor, int[] vetorConhecido) {
        contaService.estado().comTrava(() -> {
            contaService.verificarVetor(contaOrigem, vetorConhecido);
            if (!contaOrigem.temSaldo(valor)) {
                throw ContaService.saldoInsuficiente(contaOrigem);
            }
            int[] ts = contaService.eventoLocalSeNadaMudou(contaOrigem, vetorConhecido);
            registro.registrar("TRANSFERENCIA_OFFLINE_ACEITA", ts, ContaService.detalhes(
                    "idOrigem", contaOrigem.getId(), "idDestino", idDestino, "valor", valor,
                    "vetorConhecido", comoLista(vetorConhecido)));
        });
    }

    private Tpc.Resultado pedirParaALider(int lider, int idOrigem, int idDestino, BigDecimal valor) {
        ClienteInterno.Resposta<Tpc.Resultado> resposta;
        try {
            resposta = cliente.coordenar(lider, new Tpc.PedidoCoordenar(idOrigem, idDestino, valor), timeoutCoordenar);
        } catch (Exception erro) {
            registro.registrar("2PC_COORDENADOR_INDISPONIVEL", relogio.eventoLocal(), ContaService.detalhes(
                    "lider", lider, "idOrigem", idOrigem, "idDestino", idDestino, "valor", valor,
                    "erro", erro.toString()));
            throw ApiException.indisponivel("Coordenador (agencia " + lider + ") indisponivel. Se a transacao "
                    + "chegou a ser decidida, o 2PC a conclui sozinho; consulte o saldo antes de tentar de novo.");
        }
        if (resposta.corpo() == null) {
            throw ApiException.indisponivel("A agencia " + lider + " recusou a coordenacao (HTTP "
                    + resposta.status() + ": " + resposta.erro() + "). Tente novamente.");
        }
        return resposta.corpo();
    }

    public Tpc.Resultado coordenarAPedido(Tpc.PedidoCoordenar pedido) {
        if (!Integer.valueOf(config.getIdAgencia()).equals(bully.liderOuNulo())) {
            throw ApiException.conflito("Esta agencia nao e a lider.");
        }
        if (pedido.valor() == null || pedido.valor().signum() <= 0 || pedido.idOrigem() == pedido.idDestino()) {
            throw ApiException.requisicaoInvalida("Informe idOrigem e idDestino diferentes e valor maior que zero.");
        }
        return coordenador.coordenar(pedido.idOrigem(), pedido.idDestino(), pedido.valor());
    }

    public int reprocessarCreditosMortos() {
        int reprocessadas = mensageria.reprocessarMortas(config.getIdAgencia());
        registro.registrar("MENSAGENS_MORTAS_REPROCESSADAS", relogio.eventoLocal(), ContaService.detalhes(
                "fila", MensageriaConfig.nomeFilaMortas(config.getIdAgencia()), "quantidade", reprocessadas));
        return reprocessadas;
    }

    public boolean creditarRemoto(MensagemCredito mensagem) {
        Optional<Conta> encontrada = contaService.procurar(mensagem.idConta());
        if (encontrada.isEmpty()) {
            int[] ts = relogio.aoReceber(mensagem.vetorEnvio());
            registro.registrar("CREDITO_REMOTO_FALHOU", ts, ContaService.detalhes(
                    "idTransferencia", mensagem.idTransferencia(), "idConta", mensagem.idConta(),
                    "valor", mensagem.valor(), "origemAgencia", mensagem.origemAgencia(),
                    "vetorRecebido", comoLista(mensagem.vetorEnvio()), "motivo", "conta nao encontrada"));
            return false;
        }

        Conta conta = encontrada.get();
        contaService.estado().comTrava(() -> {
            int[] ts = relogio.aoReceber(mensagem.vetorEnvio());
            conta.creditar(mensagem.valor());
            contaService.estado().salvar();
            registro.registrar("TRANSFERENCIA_CREDITO_REMOTO", ts, ContaService.detalhes(
                    "idTransferencia", mensagem.idTransferencia(), "idConta", mensagem.idConta(),
                    "valor", mensagem.valor(), "origemAgencia", mensagem.origemAgencia(),
                    "vetorRecebido", comoLista(mensagem.vetorEnvio()), "novoSaldo", conta.getSaldo()));
        });
        return true;
    }

    private static List<Integer> comoLista(int[] vetor) {
        return Arrays.stream(vetor).boxed().toList();
    }
}
