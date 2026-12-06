package br.com.pucminas.iceibank.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.ObjectMapper;

import br.com.pucminas.iceibank.config.IceibankProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class TokenInternoFilter extends OncePerRequestFilter {
    public static final String CABECALHO = "x-token-interno";

    private static final List<String> ROTAS_INTERNAS = List.of("/bully/eleicao", "/bully/coordenador");
    private static final String PREFIXO_2PC = "/2pc/";

    private final byte[] token;
    private final ObjectMapper mapper;

    public TokenInternoFilter(IceibankProperties propriedades, ObjectMapper mapper) {
        this.token = propriedades.tokenInterno().getBytes(StandardCharsets.UTF_8);
        this.mapper = mapper;
    }

    public static boolean ehRotaInterna(String caminho) {
        return caminho.startsWith(PREFIXO_2PC) || ROTAS_INTERNAS.contains(caminho);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return HttpMethod.OPTIONS.matches(request.getMethod()) || !ehRotaInterna(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String recebido = request.getHeader(CABECALHO);
        boolean valido = token.length > 0 && recebido != null
                && MessageDigest.isEqual(token, recebido.getBytes(StandardCharsets.UTF_8));
        if (!valido) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            mapper.writeValue(response.getWriter(), Map.of("erro", "Token interno ausente ou invalido."));
            return;
        }
        chain.doFilter(request, response);
    }
}
