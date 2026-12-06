package br.com.pucminas.iceibank.controller;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.pucminas.iceibank.config.AgenciaConfig;
import br.com.pucminas.iceibank.service.BullyService;
import br.com.pucminas.iceibank.service.EstadoDuravel;

@RestController
public class SaudeController {
    private final AgenciaConfig config;
    private final BullyService bully;
    private final EstadoDuravel estado;

    public SaudeController(AgenciaConfig config, BullyService bully, EstadoDuravel estado) {
        this.config = config;
        this.bully = bully;
        this.estado = estado;
    }

    @GetMapping("/saude")
    public Map<String, Object> saude() {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("status", "ok");
        corpo.put("agencia", config.getIdAgencia());
        corpo.put("lider", bully.liderOuNulo());
        corpo.put("contas", estado.contas().size());
        corpo.put("transacoesCoordenadas", estado.coordenacoes().size());
        corpo.put("instante", Instant.now().toString());
        return corpo;
    }
}
