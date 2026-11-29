package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DocumentTypeControllerTest extends ApiIntegrationTest {

    @Test
    void deveCriarTipoDeDocumentoMantendoAsChavesDaResposta() throws Exception {
        enviar(POST, "/document-types", Map.of("name", "ASO", "required", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys()", containsInAnyOrder("id", "name", "required")))
                .andExpect(jsonPath("$.name").value("ASO"))
                .andExpect(jsonPath("$.required").value(true));

        Assertions.assertEquals(1, contar("document_types"));
    }

    @Test
    void naoDeveUsarIdEnviadoPeloClienteECriarNovoRegistro() throws Exception {
        DocumentType existente = criarTipo("NR-10", true);

        enviar(POST, "/document-types", Map.of("id", existente.getId(), "name", "NR-35", "required", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(not(existente.getId().intValue())))
                .andExpect(jsonPath("$.name").value("NR-35"))
                .andExpect(jsonPath("$.required").value(false));

        Assertions.assertEquals(2, contar("document_types"));
        DocumentType recarregado = documentTypeRepository.findById(existente.getId()).orElseThrow();
        Assertions.assertEquals("NR-10", recarregado.getName());
        Assertions.assertTrue(recarregado.getRequired());
    }

    @Test
    void naoDeveCriarTipoSemNomeOuComNomeEmBrancoOuLongoDemais() throws Exception {
        Map<String, Object> corpo = new HashMap<>(Map.of("required", true));
        esperarErroNoCampo(enviar(POST, "/document-types", corpo), "name");

        corpo.put("name", "   ");
        esperarErroNoCampo(enviar(POST, "/document-types", corpo), "name");

        corpo.put("name", "a".repeat(256));
        esperarErroNoCampo(enviar(POST, "/document-types", corpo), "name");

        corpo.put("name", "a".repeat(255));
        enviar(POST, "/document-types", corpo).andExpect(status().isOk());
    }

    @Test
    void naoDeveCriarTipoSemCampoRequired() throws Exception {
        esperarErroNoCampo(enviar(POST, "/document-types", Map.of("name", "ASO")), "required");
        Assertions.assertEquals(0, contar("document_types"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "", "[]", "{\"name\": {}}"})
    void deveResponder400ParaCorpoIlegivel(String corpo) throws Exception {
        esperarErro(enviar(POST, "/document-types", corpo), 400);
    }

    @Test
    void deveListarTodosOsTiposDeDocumento() throws Exception {
        criarTipo("ASO", true);
        criarTipo("Certificado NR-35", false);

        enviar(GET, "/document-types", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].keys()", containsInAnyOrder("id", "name", "required")));
    }

    @Test
    void deveBuscarTipoPorId() throws Exception {
        DocumentType type = criarTipo("ASO", true);

        enviar(GET, "/document-types/" + type.getId(), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(type.getId()))
                .andExpect(jsonPath("$.name").value("ASO"))
                .andExpect(jsonPath("$.required").value(true));
    }

    @Test
    void deveResponder404ParaTipoInexistente() throws Exception {
        esperarErro(enviar(GET, "/document-types/999", ""), 404);
        esperarErro(enviar(DELETE, "/document-types/999", ""), 404);
    }

    @Test
    void deveListarApenasTiposObrigatorios() throws Exception {
        criarTipo("ASO", true);
        criarTipo("NR-10", true);
        criarTipo("Crachá", false);

        enviar(GET, "/document-types/required", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].required").value(true))
                .andExpect(jsonPath("$[1].required").value(true));
    }

    @Test
    void deveExcluirTipoDeDocumentoSemDocumentosVinculados() throws Exception {
        DocumentType type = criarTipo("Opcional", false);

        enviar(DELETE, "/document-types/" + type.getId(), "")
                .andExpect(status().isNoContent());

        Assertions.assertEquals(0, contar("document_types"));
    }

    @Test
    void deveBloquearExclusaoDeTipoComDocumentoVinculadoCom403() throws Exception {
        Partner partner = criarParceiro("11222333000181");
        PartnerEmployee employee = criarFuncionario("João", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        employee.setPartner(partner);
        partnerEmployeeRepository.save(employee);

        DocumentType type = criarTipo("ASO", true);
        criarDocumento(employee, type, DocumentStatus.UNDER_REVIEW);

        esperarErro(enviar(DELETE, "/document-types/" + type.getId(), ""), 403)
                .andExpect(jsonPath("$.message").value("Não é possível excluir um tipo de documento que possui documentos vinculados."));

        Assertions.assertEquals(1, contar("document_types"));
    }

    @Test
    void deveRebaixarHomologadosEAtivosAoCriarNovoTipoObrigatorioPreservandoInativos() throws Exception {
        DocumentType aso = criarTipo("ASO", true);

        PartnerEmployee homologado = criarFuncionario("Maria", "52998224725", EmployeeStatus.HOMOLOGATED);
        criarDocumento(homologado, aso, DocumentStatus.VALID);

        PartnerEmployee ativo = criarFuncionario("João", "11144477735", EmployeeStatus.ACTIVE);
        criarDocumento(ativo, aso, DocumentStatus.VALID);

        PartnerEmployee inativo = criarFuncionario("Ana", "12345678909", EmployeeStatus.INACTIVE);
        criarDocumento(inativo, aso, DocumentStatus.VALID);

        enviar(POST, "/document-types", Map.of("name", "NR-35", "required", true))
                .andExpect(status().isOk());

        Assertions.assertEquals("PENDING_DOCUMENTS",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + homologado.getId(), String.class));
        Assertions.assertEquals("PENDING_DOCUMENTS",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + ativo.getId(), String.class));
        Assertions.assertEquals("INACTIVE",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + inativo.getId(), String.class));

        List<Map<String, Object>> historicos = linhas(
                "select employee_id, old_status, new_status from partner_employee_history order by employee_id");
        Assertions.assertEquals(2, historicos.size());
        Assertions.assertEquals("HOMOLOGATED", historicos.get(0).get("old_status"));
        Assertions.assertEquals("PENDING_DOCUMENTS", historicos.get(0).get("new_status"));
        Assertions.assertEquals("ACTIVE", historicos.get(1).get("old_status"));
        Assertions.assertEquals("PENDING_DOCUMENTS", historicos.get(1).get("new_status"));
    }

    @Test
    void naoDeveRebaixarElegiveisAoCriarTipoOpcional() throws Exception {
        DocumentType aso = criarTipo("ASO", true);
        PartnerEmployee ativo = criarFuncionario("João", "11144477735", EmployeeStatus.ACTIVE);
        criarDocumento(ativo, aso, DocumentStatus.VALID);

        enviar(POST, "/document-types", Map.of("name", "Crachá", "required", false))
                .andExpect(status().isOk());

        Assertions.assertEquals("ACTIVE",
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @Test
    void devePromoverPendenteElegivelAoExcluirTipoObrigatorioPreservandoInativo() throws Exception {
        DocumentType aso = criarTipo("ASO", true);
        DocumentType nr35 = criarTipo("NR-35", true);

        PartnerEmployee pendente = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        criarDocumento(pendente, aso, DocumentStatus.VALID);

        PartnerEmployee inativo = criarFuncionario("Ana", "12345678909", EmployeeStatus.INACTIVE);
        criarDocumento(inativo, aso, DocumentStatus.VALID);

        enviar(DELETE, "/document-types/" + nr35.getId(), "")
                .andExpect(status().isNoContent());

        Assertions.assertEquals("HOMOLOGATED",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + pendente.getId(), String.class));
        Assertions.assertEquals("INACTIVE",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + inativo.getId(), String.class));
        Assertions.assertEquals(1, contar("partner_employee_history"));
    }

    @Test
    void deveRebaixarQuandoUltimoTipoObrigatorioEExcluido() throws Exception {
        DocumentType unicoObrigatorio = criarTipo("NR-35", true);
        PartnerEmployee homologado = criarFuncionario("Maria", "52998224725", EmployeeStatus.HOMOLOGATED);
        PartnerEmployee ativo = criarFuncionario("João", "11144477735", EmployeeStatus.ACTIVE);

        enviar(DELETE, "/document-types/" + unicoObrigatorio.getId(), "")
                .andExpect(status().isNoContent());

        Assertions.assertEquals("PENDING_DOCUMENTS",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + homologado.getId(), String.class));
        Assertions.assertEquals("PENDING_DOCUMENTS",
                jdbcTemplate.queryForObject("select status from partner_employees where id = " + ativo.getId(), String.class));
        Assertions.assertEquals(2, contar("partner_employee_history"));
    }
}
