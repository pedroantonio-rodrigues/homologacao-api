package com.gestao.homologacao;

import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        DocumentType aso = criarTipo("ASO", true);
        criarDocumento(employee, aso, DocumentStatus.VALID);

        enviar(PATCH, "/employees/" + employee.getId() + "/status",
                Map.of("status", "ACTIVE", "observation", "a".repeat(255)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.histories[0].oldStatus").value("HOMOLOGATED"))
                .andExpect(jsonPath("$.histories[0].newStatus").value("ACTIVE"));
        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @Test
    void naoDeveAtivarFuncionarioHomologadoSemElegibilidadeSemAlterarNada() throws Exception {
        // Caso 1: sem tipo obrigatório cadastrado
        PartnerEmployee semTipo = criarFuncionario("Maria", CPF, EmployeeStatus.HOMOLOGATED);
        esperarErro(enviar(PATCH, "/employees/" + semTipo.getId() + "/status", Map.of("status", "ACTIVE")), 403);
        Assertions.assertEquals("HOMOLOGATED",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + semTipo.getId(), String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));

        // Caso 2: tipo obrigatório cadastrado, mas documento ainda em revisão
        DocumentType aso = criarTipo("ASO", true);
        criarDocumento(semTipo, aso, DocumentStatus.UNDER_REVIEW);
        esperarErro(enviar(PATCH, "/employees/" + semTipo.getId() + "/status", Map.of("status", "ACTIVE")), 403);
        Assertions.assertEquals("HOMOLOGATED",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + semTipo.getId(), String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @Test
    void naoDeveAtivarFuncionarioNaoHomologado() throws Exception {
        for (EmployeeStatus inicial : List.of(EmployeeStatus.PENDING_DOCUMENTS, EmployeeStatus.INACTIVE)) {
            limparBanco();
            DocumentType tipo = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", CPF, inicial);
            criarDocumento(employee, tipo, DocumentStatus.VALID);

            esperarErro(enviar(PATCH, "/employees/" + employee.getId() + "/status", Map.of("status", "ACTIVE")), 403);
            Assertions.assertEquals(inicial.name(),
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));
            Assertions.assertEquals(0, contar("partner_employee_history"));
        }
    }

    @ParameterizedTest
    @EnumSource(value = EmployeeStatus.class, names = {"PENDING_DOCUMENTS", "HOMOLOGATED", "ACTIVE"})
    void deveInativarAPartirDeQualquerOutroStatusGerandoHistorico(EmployeeStatus statusInicial) throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, statusInicial);

        enviar(PATCH, "/employees/" + employee.getId() + "/status",
                Map.of("status", "INACTIVE", "observation", "Desligamento"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"))
                .andExpect(jsonPath("$.histories[0].oldStatus").value(statusInicial.name()))
                .andExpect(jsonPath("$.histories[0].newStatus").value("INACTIVE"))
                .andExpect(jsonPath("$.histories[0].observation").value("Desligamento"));

        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @ParameterizedTest
    @EnumSource(EmployeeStatus.class)
    void naoDeveAceitarHomologatedPendingDocumentsOuStatusAtualNoPatch(EmployeeStatus statusInicial) throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, statusInicial);
        DocumentType aso = criarTipo("ASO", true);
        criarDocumento(employee, aso, DocumentStatus.VALID);

        for (EmployeeStatus recusado : List.of(
                EmployeeStatus.HOMOLOGATED, EmployeeStatus.PENDING_DOCUMENTS, statusInicial)) {
            esperarErro(enviar(PATCH, "/employees/" + employee.getId() + "/status",
                    Map.of("status", recusado.name())), 403);
        }

        Assertions.assertEquals(statusInicial.name(),
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @Test
    void deveReativarInativoElegivelComoHomologatedComHistorico() throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.INACTIVE);
        DocumentType aso = criarTipo("ASO", true);
        criarDocumento(employee, aso, DocumentStatus.VALID);
        String obs = "a".repeat(255);

        enviar(POST, "/employees/" + employee.getId() + "/reactivation", Map.of("observation", obs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HOMOLOGATED"))
                .andExpect(jsonPath("$.observation").value(obs))
                .andExpect(jsonPath("$.histories[0].oldStatus").value("INACTIVE"))
                .andExpect(jsonPath("$.histories[0].newStatus").value("HOMOLOGATED"))
                .andExpect(jsonPath("$.histories[0].observation").value(obs));

        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @Test
    void deveReativarInativoNaoElegivelComoPendingDocumentsComOuSemCorpo() throws Exception {
        // Sem corpo HTTP
        PartnerEmployee semCorpo = criarFuncionario("Maria", CPF, EmployeeStatus.INACTIVE);
        criarTipo("ASO", true);

        mockMvc.perform(post("/employees/" + semCorpo.getId() + "/reactivation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_DOCUMENTS"))
                .andExpect(jsonPath("$.observation").value("Reativação manual do funcionário"))
                .andExpect(jsonPath("$.histories[0].oldStatus").value("INACTIVE"))
                .andExpect(jsonPath("$.histories[0].newStatus").value("PENDING_DOCUMENTS"))
                .andExpect(jsonPath("$.histories[0].observation").value("Reativação manual do funcionário"));

        // Com JSON vazio e sem nenhum tipo obrigatório no sistema
        limparBanco();
        PartnerEmployee semTipoObrigatorio = criarFuncionario("João", CPF, EmployeeStatus.INACTIVE);
        DocumentType opcional = criarTipo("Crachá", false);
        criarDocumento(semTipoObrigatorio, opcional, DocumentStatus.VALID);

        enviar(POST, "/employees/" + semTipoObrigatorio.getId() + "/reactivation", Map.of())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_DOCUMENTS"))
                .andExpect(jsonPath("$.observation").value("Reativação manual do funcionário"))
                .andExpect(jsonPath("$.histories[0].observation").value("Reativação manual do funcionário"));

        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @ParameterizedTest
    @EnumSource(value = EmployeeStatus.class, names = {"PENDING_DOCUMENTS", "HOMOLOGATED", "ACTIVE"})
    void naoDeveReativarFuncionarioQueNaoEstaInativo(EmployeeStatus statusInicial) throws Exception {
        PartnerEmployee employee = criarFuncionario("Maria", CPF, statusInicial);

        esperarErro(enviar(POST, "/employees/" + employee.getId() + "/reactivation", Map.of()), 403);

        Assertions.assertEquals(statusInicial.name(),
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @Test
    void deveValidarObservacaoCorpoEExistenciaNaReativacao() throws Exception {
        esperarErro(enviar(POST, "/employees/999/reactivation", Map.of()), 404);

        PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.INACTIVE);

        esperarErroNoCampo(enviar(POST, "/employees/" + employee.getId() + "/reactivation",
                Map.of("observation", "a".repeat(256))), "observation");
        esperarErro(enviar(POST, "/employees/" + employee.getId() + "/reactivation", "{"), 400);

        Assertions.assertEquals("INACTIVE",
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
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

    @Test
    void deveGravarMotivoPadraoNoFuncionarioENoHistoricoQuandoObservacaoAusenteOuEmBranco() throws Exception {
        for (String observacaoJson : List.of("", ", \"observation\": null", ", \"observation\": \"\"", ", \"observation\": \"   \"")) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", CPF, EmployeeStatus.HOMOLOGATED);
            criarDocumento(employee, aso, DocumentStatus.VALID);

            // Ativação sem observação ou em branco
            enviar(PATCH, "/employees/" + employee.getId() + "/status",
                    "{\"status\": \"ACTIVE\"" + observacaoJson + "}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.observation").value("Ativação manual do funcionário"))
                    .andExpect(jsonPath("$.histories[0].observation").value("Ativação manual do funcionário"));

            Assertions.assertEquals("Ativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employees where id = ?",
                            String.class, employee.getId()));
            Assertions.assertEquals("Ativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employee_history order by id desc limit 1",
                            String.class));

            // Inativação sem observação ou em branco
            enviar(PATCH, "/employees/" + employee.getId() + "/status",
                    "{\"status\": \"INACTIVE\"" + observacaoJson + "}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.observation").value("Inativação manual do funcionário"))
                    .andExpect(jsonPath("$.histories[1].observation").value("Inativação manual do funcionário"));

            Assertions.assertEquals("Inativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employees where id = ?",
                            String.class, employee.getId()));
            Assertions.assertEquals("Inativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employee_history order by id desc limit 1",
                            String.class));

            // Reativação com observação nula ou em branco (ou JSON vazio)
            String corpoReativacao = observacaoJson.isEmpty()
                    ? "{}"
                    : "{" + observacaoJson.substring(2) + "}";
            enviar(POST, "/employees/" + employee.getId() + "/reactivation", corpoReativacao)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("HOMOLOGATED"))
                    .andExpect(jsonPath("$.observation").value("Reativação manual do funcionário"))
                    .andExpect(jsonPath("$.histories[2].observation").value("Reativação manual do funcionário"));

            Assertions.assertEquals("Reativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employees where id = ?",
                            String.class, employee.getId()));
            Assertions.assertEquals("Reativação manual do funcionário",
                    jdbcTemplate.queryForObject("select observation from partner_employee_history order by id desc limit 1",
                            String.class));
        }
    }
}
