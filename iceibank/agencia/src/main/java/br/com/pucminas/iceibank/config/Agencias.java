package br.com.pucminas.iceibank.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class Agencias {
    private final String hosts;
    private final int offset;

    @Autowired
    public Agencias(AgenciaConfig config, BullyProperties propriedades) {
        this(propriedades.hostAgencias(), config.getOffset());
    }

    public Agencias(String hosts, int offset) {
        this.hosts = hosts;
        this.offset = offset;
    }

    public String url(int idAgencia) {
        return url(hosts, offset, idAgencia);
    }

    public static String url(String hosts, int offset, int idAgencia) {
        String sobrescrita = System.getenv("AGENCIA_URL_" + idAgencia);
        if (sobrescrita != null && !sobrescrita.isBlank()) {
            return sobrescrita.trim();
        }
        String[] lista = hosts.split(",");
        String host = lista.length > idAgencia ? lista[idAgencia].trim() : lista[0].trim();
        return "http://" + host + ":" + AgenciaConfig.portaDaAgencia(offset, idAgencia);
    }
}
