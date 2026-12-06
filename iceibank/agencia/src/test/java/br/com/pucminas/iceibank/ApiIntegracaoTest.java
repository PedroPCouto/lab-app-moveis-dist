package br.com.pucminas.iceibank;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "iceibank.agencia-id=0",
        "iceibank.pasta-dados=${java.io.tmpdir}/iceibank-testes-${random.uuid}",
        "iceibank.token-interno=segredo-de-teste",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "iceibank.bully.habilitado=false"
})
class ApiIntegracaoTest {
    @Autowired
    private MockMvc mockMvc;

    private String autenticar(String usuario, String senha) throws Exception {
        String corpo = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"usuario\":\"%s\",\"senha\":\"%s\"}".formatted(usuario, senha)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(corpo, "$.token");
    }

    @Test
    void semTokenRetorna401() throws Exception {
        mockMvc.perform(get("/contas/0"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.erro").exists());
    }

    @Test
    void tokenInvalidoRetorna401() throws Exception {
        mockMvc.perform(get("/contas/0").header(HttpHeaders.AUTHORIZATION, "Bearer nao-e-um-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void statusEPublico() throws Exception {
        mockMvc.perform(get("/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idAgencia").value(0))
                .andExpect(jsonPath("$.numeroAgencias").value(3));
    }

    @Test
    void loginComSenhaErradaRetorna401() throws Exception {
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"usuario\":\"ana\",\"senha\":\"errada\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fluxoCompletoComTokenValido() throws Exception {
        String token = autenticar("ana", "ana123");

        mockMvc.perform(post("/contas")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":9,\"nomeAluno\":\"Ana\",\"saldoInicial\":100}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saldo").value(100.00));

        mockMvc.perform(post("/contas/9/depositar")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":50}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saldo").value(150.00));

        mockMvc.perform(get("/contas/9").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dono").value("ana"));
    }

    @Test
    void contaDeOutraParticaoERecusada() throws Exception {
        String token = autenticar("ana", "ana123");

        mockMvc.perform(post("/contas")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":7,\"nomeAluno\":\"Ana\",\"saldoInicial\":10}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro").value(
                        org.hamcrest.Matchers.containsString("nao pertence a esta agencia")));
    }

    @Test
    void rotaDeCreditoRemotoDoSprint1DeixouDeExistir() throws Exception {
        String token = autenticar("ana", "ana123");

        mockMvc.perform(post("/contas/0/creditar-remoto")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":10,\"vetorEnvio\":[0,5,0],\"origemAgencia\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.erro").exists());
    }

    @Test
    void bullyLiderEPublicoEMostraLiderNulaSemEleicao() throws Exception {
        mockMvc.perform(get("/bully/lider"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idAgencia").value(0))
                .andExpect(jsonPath("$.liderAtual").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void sincronizacaoComVetorVelhoDevolve409ComOsDoisVetoresEAConta() throws Exception {
        String token = autenticar("ana", "ana123");
        String bearer = "Bearer " + token;
        mockMvc.perform(post("/contas").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":12,\"nomeAluno\":\"Ana\",\"saldoInicial\":100}"))
                .andExpect(status().isCreated());

        String conta = mockMvc.perform(get("/contas/12").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vetorAtual").isArray())
                .andReturn().getResponse().getContentAsString();
        java.util.List<Integer> vetorAntigo = JsonPath.read(conta, "$.vetorAtual");

        mockMvc.perform(post("/contas/12/depositar").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"valor\":50}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/contas/12/sincronizar").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idOperacao\":\"t1\",\"tipo\":\"SAQUE\",\"valor\":30,\"vetorConhecido\":"
                                + vetorAntigo + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.erro").exists())
                .andExpect(jsonPath("$.vetorConhecido").isArray())
                .andExpect(jsonPath("$.vetorAtual").isArray())
                .andExpect(jsonPath("$.contaAtual.saldo").value(150.00));
    }

    @Test
    void rotasInternasExigemOTokenInterno() throws Exception {
        mockMvc.perform(get("/2pc/transacoes"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.erro").value("Token interno ausente ou invalido."));
        mockMvc.perform(get("/2pc/transacoes").header("x-token-interno", "errado"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/bully/eleicao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"origemId\":0,\"vetorEnvio\":[1,0,0]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/2pc/transacoes").header("x-token-interno", "segredo-de-teste"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coordenacoes").isArray())
                .andExpect(jsonPath("$.participacoes").isArray());
    }

    @Test
    void tokenInternoNaoSubstituiOJwtNasRotasDeCliente() throws Exception {
        mockMvc.perform(get("/contas/0").header("x-token-interno", "segredo-de-teste"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void saudeEPublicaParaOHealthcheck() throws Exception {
        mockMvc.perform(get("/saude"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.agencia").value(0));
    }

    @Test
    void contaMostraReservadoEDisponivel() throws Exception {
        String bearer = "Bearer " + autenticar("ana", "ana123");
        mockMvc.perform(post("/contas").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":15,\"nomeAluno\":\"Ana\",\"saldoInicial\":80}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reservado").value(0.0))
                .andExpect(jsonPath("$.disponivel").value(80.0));
    }

    @Test
    void transferenciaSemLiderDa503() throws Exception {
        String bearer = "Bearer " + autenticar("ana", "ana123");
        mockMvc.perform(post("/contas").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":18,\"nomeAluno\":\"Ana\",\"saldoInicial\":80}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/transferencias").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idOrigem\":18,\"idDestino\":1,\"valor\":10}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.erro").value(org.hamcrest.Matchers.containsString("Sem lider")));
    }

    @Test
    void rotaInexistenteSemTokenTambemRetorna401() throws Exception {
        mockMvc.perform(post("/contas/0/creditar-remoto")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valor\":10,\"vetorEnvio\":[0,5,0],\"origemAgencia\":1}"))
                .andExpect(status().isUnauthorized());
    }
}
