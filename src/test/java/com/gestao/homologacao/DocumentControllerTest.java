package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DocumentControllerTest extends ApiIntegrationTest {

    private Document documentoEmRevisao() {
        PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType type = criarTipo("ASO", true);
        return criarDocumento(employee, type, DocumentStatus.UNDER_REVIEW);
    }

    private String rotaDeRevisao(Document document) {
        return "/documents/" + document.getId() + "/status";
    }

    private void esperarDocumentoIntocado() {
        Assertions.assertEquals("UNDER_REVIEW",
                jdbcTemplate.queryForObject("select status from documents", String.class));
        Assertions.assertEquals(0, contar("document_history"));
        Assertions.assertEquals(0, contar("partner_employee_history"));
        Assertions.assertEquals("PENDING_DOCUMENTS",
                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
    }

    @Test
    void deveAprovarSemObservacaoGerandoHistoricoEHomologandoOFuncionario() throws Exception {
        Document document = documentoEmRevisao();

        enviar(PATCH, rotaDeRevisao(document), Map.of("status", "VALID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALID"));

        List<Map<String, Object>> historicoDoDocumento =
                linhas("select status_at_time, observation, document_id from document_history");
        Assertions.assertEquals(1, historicoDoDocumento.size());
        Assertions.assertEquals("VALID", historicoDoDocumento.get(0).get("status_at_time"));
        Assertions.assertNull(historicoDoDocumento.get(0).get("observation"));
        Assertions.assertEquals(document.getId(), historicoDoDocumento.get(0).get("document_id"));

        List<Map<String, Object>> historicoDoFuncionario =
                linhas("select old_status, new_status from partner_employee_history");
        Assertions.assertEquals(1, historicoDoFuncionario.size());
        Assertions.assertEquals("PENDING_DOCUMENTS", historicoDoFuncionario.get(0).get("old_status"));
        Assertions.assertEquals("HOMOLOGATED", historicoDoFuncionario.get(0).get("new_status"));
    }

    @Test
    void deveRejeitarComObservacaoGerandoHistoricoSemHomologar() throws Exception {
        Document document = documentoEmRevisao();
        String observacao = "a".repeat(255);

        enviar(PATCH, rotaDeRevisao(document), Map.of("status", "REJECTED", "observation", observacao))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        Assertions.assertEquals(observacao,
                jdbcTemplate.queryForObject("select observation from documents", String.class));
        Assertions.assertEquals(observacao,
                jdbcTemplate.queryForObject("select observation from document_history", String.class));
        Assertions.assertEquals("REJECTED",
                jdbcTemplate.queryForObject("select status_at_time from document_history", String.class));
        Assertions.assertEquals(0, contar("partner_employee_history"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\": \"REJECTED\"}",
            "{\"status\": \"REJECTED\", \"observation\": null}",
            "{\"status\": \"REJECTED\", \"observation\": \"\"}",
            "{\"status\": \"REJECTED\", \"observation\": \" \\t\\n \"}"})
    void naoDeveRejeitarSemObservacao(String corpo) throws Exception {
        Document document = documentoEmRevisao();

        esperarErroNoCampo(enviar(PATCH, rotaDeRevisao(document), corpo), "observation");
        esperarDocumentoIntocado();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNDER_REVIEW", "EXPIRED"})
    void naoDeveAceitarStatusDiferenteDeValidOuRejected(String statusEnviado) throws Exception {
        Document document = documentoEmRevisao();

        esperarErroNoCampo(enviar(PATCH, rotaDeRevisao(document),
                Map.of("status", statusEnviado, "observation", "motivo")), "status");
        esperarDocumentoIntocado();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "{\"status\": \"APROVADO\"}", "{\"status\": 0}", "{\"status\": \"0\"}"})
    void naoDeveAceitarCorpoIlegivel(String corpo) throws Exception {
        Document document = documentoEmRevisao();

        esperarErro(enviar(PATCH, rotaDeRevisao(document), corpo), 400);
        esperarDocumentoIntocado();
    }

    @Test
    void naoDeveAceitarRevisaoSemStatusOuComObservacaoLongaDemais() throws Exception {
        Document document = documentoEmRevisao();
        Map<String, Object> corpo = new HashMap<>();

        esperarErroNoCampo(enviar(PATCH, rotaDeRevisao(document), corpo), "status");

        for (String statusEnviado : new String[]{"VALID", "REJECTED"}) {
            corpo.put("status", statusEnviado);
            corpo.put("observation", "a".repeat(256));
            esperarErroNoCampo(enviar(PATCH, rotaDeRevisao(document), corpo), "observation");
        }
        esperarDocumentoIntocado();
    }

    @Test
    void naoDeveAceitarOFormatoAntigoComParametrosNaUrl() throws Exception {
        Document document = documentoEmRevisao();

        esperarErro(mockMvc.perform(patch(rotaDeRevisao(document)).param("status", "VALID")), 400);
        esperarDocumentoIntocado();
    }

    @Test
    void deveResponder404ParaDocumentoInexistente() throws Exception {
        esperarErro(enviar(PATCH, "/documents/999/status", Map.of("status", "VALID")), 404);
        esperarErro(mockMvc.perform(get("/documents/download/999")), 404);
    }

    @Test
    void deveResponder404QuandoOArquivoNaoExisteNoDisco() throws Exception {
        Document document = documentoEmRevisao();

        esperarErro(mockMvc.perform(get("/documents/download/" + document.getId())), 404);

        jdbcTemplate.update("update documents set file_path = null");
        esperarErro(mockMvc.perform(get("/documents/download/" + document.getId())), 404);
    }

    @Test
    void deveBaixarDocumentoAntigoSemNomeOriginal() throws Exception {
        Path arquivo = Path.of("target/test-uploads/antigo-sem-nome.pdf");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, "conteudo");
        Document document = documentoEmRevisao();
        jdbcTemplate.update("update documents set file_name = null, file_path = 'antigo-sem-nome.pdf'");

        mockMvc.perform(get("/documents/download/" + document.getId()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename=\"antigo-sem-nome.pdf\""));
    }

    @Test
    void deveResponder403AoExcluirTipoDeDocumentoEmUso() throws Exception {
        Document document = documentoEmRevisao();

        esperarErro(
                mockMvc.perform(delete("/document-types/" + document.getDocumentType().getId())), 403)
                .andExpect(jsonPath("$.message").value("Não é possível excluir um tipo de documento que possui documentos vinculados."));

        Assertions.assertEquals(1, contar("document_types"));
    }

    @Test
    void oBancoDeveBarrarExclusaoDeTipoComDocumentoSeEscaparDaVerificacaoDoServico() {
        Document document = documentoEmRevisao();

        Assertions.assertThrows(DataIntegrityViolationException.class,
                () -> documentTypeRepository.deleteById(document.getDocumentType().getId()));
        Assertions.assertEquals(1, contar("document_types"));
    }

    @Test
    void deveResponder400ParaUploadIncompletoOuComParametroErrado() throws Exception {
        MockMultipartFile arquivo = new MockMultipartFile("file", "aso.pdf", "application/pdf", new byte[]{1});

        esperarErro(mockMvc.perform(multipart("/documents/upload").file(arquivo).param("typeId", "1")), 400);
        esperarErro(mockMvc.perform(multipart("/documents/upload").param("employeeId", "1").param("typeId", "1")),
                400);
        esperarErro(mockMvc.perform(multipart("/documents/upload").file(arquivo)
                .param("employeeId", "abc").param("typeId", "1")), 400);
        esperarErro(mockMvc.perform(post("/documents/upload").param("employeeId", "1").param("typeId", "1")), 400);
        Assertions.assertEquals(0, contar("documents"));
    }
}
