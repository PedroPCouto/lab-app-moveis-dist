package br.com.pucminas.iceibank.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.dto.Tpc;
import br.com.pucminas.iceibank.service.BullyService;
import br.com.pucminas.iceibank.service.Coordenador;
import br.com.pucminas.iceibank.service.EstadoDuravel;
import br.com.pucminas.iceibank.service.Participante;
import br.com.pucminas.iceibank.service.RelogioVetorial;
import br.com.pucminas.iceibank.service.TransferenciaService;

@RestController
@RequestMapping("/2pc")
public class ProtocoloController {
    private final AgenciaConfig config;
    private final Participante participante;
    private final Coordenador coordenador;
    private final TransferenciaService transferencias;
    private final EstadoDuravel estado;
    private final RelogioVetorial relogio;
    private final BullyService bully;

    public ProtocoloController(AgenciaConfig config, Participante participante, Coordenador coordenador,
                               TransferenciaService transferencias, EstadoDuravel estado, RelogioVetorial relogio,
                               BullyService bully) {
        this.config = config;
        this.participante = participante;
        this.coordenador = coordenador;
        this.transferencias = transferencias;
        this.estado = estado;
        this.relogio = relogio;
        this.bully = bully;
    }

    @PostMapping("/coordenar")
    public ResponseEntity<Tpc.Resultado> coordenar(@RequestBody Tpc.PedidoCoordenar pedido) {
        Tpc.Resultado resultado = transferencias.coordenarAPedido(pedido);
        return ResponseEntity.status(resultado.commit() ? HttpStatus.OK : HttpStatus.UNPROCESSABLE_CONTENT)
                .body(resultado);
    }

    @PostMapping("/preparar")
    public Tpc.Voto preparar(@RequestBody Tpc.PedidoPreparar pedido) {
        return participante.preparar(pedido);
    }

    @PostMapping("/decidir")
    public ResponseEntity<Tpc.RespostaDecisao> decidir(@RequestBody Tpc.PedidoDecisao pedido) {
        Tpc.RespostaDecisao resposta = participante.decidir(pedido);
        return ResponseEntity.status(resposta.erro() != null ? HttpStatus.CONFLICT : HttpStatus.OK).body(resposta);
    }

    @GetMapping("/status/{txId}")
    public Tpc.Status status(@PathVariable String txId) {
        return coordenador.statusDe(txId);
    }

    @GetMapping("/transacoes")
    public Map<String, Object> transacoes() {
        return estado.comTrava(() -> {
            Map<String, Object> corpo = new LinkedHashMap<>();
            corpo.put("agencia", config.getIdAgencia());
            corpo.put("lider", bully.liderOuNulo());
            corpo.put("coordenacoes", estado.coordenacoesOrdenadas());
            corpo.put("participacoes", estado.participacoesOrdenadas());
            corpo.put("contas", estado.contas().values().stream()
                    .sorted(java.util.Comparator.comparingInt(c -> c.getId()))
                    .map(c -> Map.of("id", c.getId(), "saldo", c.getSaldo(), "reservado", c.getReservado()))
                    .toList());
            corpo.put("vetor", relogio.valorAtual());
            return corpo;
        });
    }
}
