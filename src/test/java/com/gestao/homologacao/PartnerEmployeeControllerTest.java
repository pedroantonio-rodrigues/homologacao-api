package com.gestao.homologacao;

import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PartnerEmployeeControllerTest extends ApiIntegrationTest {

    private static final String CPF = "52998224725";

    private Map<String, Object> corpoValido() {
        return new HashMap<>(Map.of("name", "Maria Souza", "cpf", CPF, "position", "Eletricista"));
    }

    private String rotaDeCriacao() {
        Partner partner = criarParceiro("11222333000181");
        return "/partners/" + partner.getId() + "/employees";
    }

    @Test
    void deveCriarFuncionarioNaRotaDoParceiroGravandoOCargo() throws Exception {
        enviar(POST, rotaDeCriacao(), corpoValido())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value("Eletricista"))
                .andExpect(jsonPath("$.status").value("PENDING_DOCUMENTS"))
                .andExpect(jsonPath("$.partnerName").value("Parceiro 11222333000181"));

        Assertions.assertEquals("Eletricista",
                jdbcTemplate.queryForObject("select \"position\" from partner_employees", String.class));
        mockMvc.perform(get("/employees/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value("Eletricista"));
    }

    @Test
    void naoDeveAceitarIdNemStatusNaCriacao() throws Exception {
        PartnerEmployee existente = criarFuncionario("Antigo", "11144477735", EmployeeStatus.INACTIVE);
        Map<String, Object> corpo = corpoValido();
        corpo.put("id", existente.getId());
        corpo.put("status", "ACTIVE");

        enviar(POST, rotaDeCriacao(), corpo)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_DOCUMENTS"));
        Assertions.assertEquals(2, contar("partner_employees"));
    }

    @Test
    void naoDeveManterARotaAntigaDeCriacao() throws Exception {
        Partner partner = criarParceiro("11222333000181");

        esperarErro(enviar(POST, "/employees/" + partner.getId(), corpoValido()), 405);
        Assertions.assertEquals(0, contar("partner_employees"));
    }

    @Test
    void deveManterOCorsNaRotaNova() throws Exception {
        mockMvc.perform(options("/partners/1/employees")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"52998224724", "529.982.247-25", "11111111111", "123"})
    void naoDeveCriarFuncionarioComCpfInvalido(String cpf) throws Exception {
        Map<String, Object> corpo = corpoValido();
        corpo.put("cpf", cpf);

        esperarErroNoCampo(enviar(POST, rotaDeCriacao(), corpo), "cpf");
        Assertions.assertEquals(0, contar("partner_employees"));
    }

    @Test
    void naoDeveCriarFuncionarioSemCamposObrigatoriosOuComTextoLongoDemais() throws Exception {
        String rota = rotaDeCriacao();
        for (String campo : List.of("name", "cpf", "position")) {
            Map<String, Object> corpo = corpoValido();
            corpo.remove(campo);
            esperarErroNoCampo(enviar(POST, rota, corpo), campo);
        }
        for (String campo : List.of("name", "position")) {
            Map<String, Object> corpo = corpoValido();
            corpo.put(campo, "  ");
            esperarErroNoCampo(enviar(POST, rota, corpo), campo);
            corpo.put(campo, "a".repeat(256));
            esperarErroNoCampo(enviar(POST, rota, corpo), campo);
        }
        Assertions.assertEquals(0, contar("partner_employees"));
    }

    @Test
    void deveResponder404ParaParceiroOuFuncionarioInexistente() throws Exception {
        esperarErro(enviar(POST, "/partners/999/employees", corpoValido()), 404);
        esperarErro(mockMvc.perform(get("/employees/999")), 404);
        esperarErro(enviar(PATCH, "/employees/999/status", Map.of("status", "INACTIVE")), 404);
    }

    @Test
    void deveResponder400ParaParametroDeTipoErradoOuCorpoMalformado() throws Exception {
        esperarErro(enviar(POST, "/partners/abc/employees", corpoValido()), 400)
                .andExpect(jsonPath("$.message").value("Valor inválido para o parâmetro 'partnerId'"));
        esperarErro(mockMvc.perform(get("/employees/abc")), 400);
        esperarErro(mockMvc.perform(get("/employees").param("status", "QUALQUER")), 400);
        esperarErro(enviar(POST, rotaDeCriacao(), "{\"name\": "), 400);
    }

    @Test
    void deveResponder409ParaCpfRepetidoSemExporDetalhesDoBanco() throws Exception {
        criarFuncionario("Antigo", CPF, EmployeeStatus.PENDING_DOCUMENTS);

        String resposta = esperarErro(enviar(POST, rotaDeCriacao(), corpoValido()), 409)
                .andReturn().getResponse().getContentAsString().toLowerCase();

        for (String termo : List.of("sql", "constraint", "insert", "partner_employees", "duplicate", CPF)) {
            Assertions.assertFalse(resposta.contains(termo), "A resposta expõe: " + termo);
        }
        Assertions.assertEquals(1, contar("partner_employees"));
    }

    @Test
    void deveAlterarOStatusGerandoHistorico() throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.HOMOLOGATED);

        enviar(PATCH, "/employees/" + employee.getId() + "/status",
                Map.of("status", "ACTIVE", "observation", "a".repeat(255)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.histories[0].oldStatus").value("HOMOLOGATED"))
                .andExpect(jsonPath("$.histories[0].newStatus").value("ACTIVE"));
        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @Test
    void naoDeveAtivarFuncionarioNaoHomologado() throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.PENDING_DOCUMENTS);

        esperarErro(enviar(PATCH, "/employees/" + employee.getId() + "/status", Map.of("status", "ACTIVE")), 403);
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{\"status\": null}", "{\"status\": \"QUALQUER\"}",
            "{\"status\": 0}", "{\"status\": \"0\"}", "{status}"})
    void naoDeveAlterarOStatusComCorpoInvalido(String corpo) throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.HOMOLOGATED);

        esperarErro(enviar(PATCH, "/employees/" + employee.getId() + "/status", corpo), 400);

        Assertions.assertEquals("HOMOLOGATED",
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @Test
    void naoDeveAceitarObservacaoDeStatusLongaDemais() throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.HOMOLOGATED);

        esperarErroNoCampo(enviar(PATCH, "/employees/" + employee.getId() + "/status",
                Map.of("status", "INACTIVE", "observation", "a".repeat(256))), "observation");
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }
}
