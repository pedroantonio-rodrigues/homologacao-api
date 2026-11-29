package com.gestao.homologacao;

import com.fasterxml.jackson.databind.JsonNode;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentHistory;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.repositories.DocumentHistoryRepository;
import com.gestao.homologacao.services.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DocumentLifecycleApiTest extends ApiIntegrationTest {

    @Autowired
    private DocumentHistoryRepository documentHistoryRepository;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Value("${file.upload-dir}")
    private String uploadDir;

    private final List<Path> arquivosCriados = new ArrayList<>();

    @AfterEach
    void limparArquivos() throws IOException {
        for (Path arquivo : arquivosCriados) {
            Files.deleteIfExists(arquivo);
        }
        arquivosCriados.clear();
    }

    @Test
    void devePermitirRevisaoDeUnderReviewParaValidEParaRejectedEExporObservationNosDoisEndpoints() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Ana", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("NR-10", false);
        Document doc = criarDocumento(funcionario, tipo, DocumentStatus.UNDER_REVIEW);

        // UNDER_REVIEW -> VALID
        enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                Map.of("status", "VALID", "observation", "Certificado conferido"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALID"))
                .andExpect(jsonPath("$.observation").value("Certificado conferido"));

        assertEquals(1, contar("document_history"));

        // VALID -> REJECTED
        enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                Map.of("status", "REJECTED", "observation", "Assinatura divergente"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.observation").value("Assinatura divergente"));

        assertEquals(2, contar("document_history"));

        // Verifica observation exposta em GET /documents/employee/{id}
        mockMvc.perform(get("/documents/employee/" + funcionario.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].status").value("REJECTED"))
                .andExpect(jsonPath("$[0].observation").value("Assinatura divergente"));

        // Verifica observation exposta também em GET /employees/{id} (mapeamento compartilhado)
        mockMvc.perform(get("/employees/" + funcionario.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents", hasSize(1)))
                .andExpect(jsonPath("$.documents[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.documents[0].observation").value("Assinatura divergente"));
    }

    @Test
    void devePermitirRevisaoDeUnderReviewParaRejected() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Bruno", "11144477735", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("ASO", true);
        Document doc = criarDocumento(funcionario, tipo, DocumentStatus.UNDER_REVIEW);

        enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                Map.of("status", "REJECTED", "observation", "Exame sem carimbo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.observation").value("Exame sem carimbo"));

        Document atualizado = documentRepository.findById(doc.getId()).orElseThrow();
        assertEquals(DocumentStatus.REJECTED, atualizado.getStatus());
        assertEquals("Exame sem carimbo", atualizado.getObservation());
        assertEquals(1, contar("document_history"));
    }

    @Test
    void naoDevePermitirRepetirStatusValidNemAlterarStatusFinaisRejectedEExpired() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Carla", "39053344705", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("NR-35", true);

        Document docValid = criarDocumento(funcionario, tipo, DocumentStatus.VALID);
        docValid.setObservation("Aprovado");
        documentRepository.save(docValid);

        Document docRejected = criarDocumento(funcionario, tipo, DocumentStatus.REJECTED);
        docRejected.setObservation("Rejeitado");
        documentRepository.save(docRejected);

        Document docExpired = criarDocumento(funcionario, tipo, DocumentStatus.EXPIRED);
        docExpired.setObservation("Vencido");
        documentRepository.save(docExpired);

        // VALID -> VALID
        esperarErro(enviar(HttpMethod.PATCH, "/documents/" + docValid.getId() + "/status",
                Map.of("status", "VALID", "observation", "Repetido")), 403);
        // REJECTED -> VALID e REJECTED -> REJECTED
        esperarErro(enviar(HttpMethod.PATCH, "/documents/" + docRejected.getId() + "/status",
                Map.of("status", "VALID", "observation", "Tentativa")), 403);
        esperarErro(enviar(HttpMethod.PATCH, "/documents/" + docRejected.getId() + "/status",
                Map.of("status", "REJECTED", "observation", "Repetido")), 403);
        // EXPIRED -> VALID e EXPIRED -> REJECTED
        esperarErro(enviar(HttpMethod.PATCH, "/documents/" + docExpired.getId() + "/status",
                Map.of("status", "VALID", "observation", "Tentativa")), 403);
        esperarErro(enviar(HttpMethod.PATCH, "/documents/" + docExpired.getId() + "/status",
                Map.of("status", "REJECTED", "observation", "Tentativa")), 403);

        // Nenhum documento foi alterado e nenhum histórico foi gravado
        assertEquals(DocumentStatus.VALID, documentRepository.findById(docValid.getId()).orElseThrow().getStatus());
        assertEquals("Aprovado", documentRepository.findById(docValid.getId()).orElseThrow().getObservation());
        assertEquals(DocumentStatus.REJECTED, documentRepository.findById(docRejected.getId()).orElseThrow().getStatus());
        assertEquals("Rejeitado", documentRepository.findById(docRejected.getId()).orElseThrow().getObservation());
        assertEquals(DocumentStatus.EXPIRED, documentRepository.findById(docExpired.getId()).orElseThrow().getStatus());
        assertEquals("Vencido", documentRepository.findById(docExpired.getId()).orElseThrow().getObservation());
        assertEquals(0, contar("document_history"));
    }

    @Test
    void deveExcluirDocumentoEmRevisaoSemHistoricoERemoverArquivoFisicoAposCommit() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Diego", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("ASO", true);
        Long docId = fazerUpload(funcionario.getId(), tipo.getId(), "aso.pdf");
        Path arquivo = resolverArquivo(documentRepository.findById(docId).orElseThrow().getFilePath());

        assertTrue(Files.exists(arquivo));

        mockMvc.perform(delete("/documents/" + docId))
                .andExpect(status().isNoContent());

        assertFalse(documentRepository.existsById(docId));
        assertFalse(Files.exists(arquivo));
    }

    @Test
    void naoDeveExcluirDocumentoDeFuncionarioHomologado() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Elena", "52998224725", EmployeeStatus.HOMOLOGATED);
        DocumentType tipo = criarTipo("ASO", true);
        Long docId = fazerUpload(funcionario.getId(), tipo.getId(), "aso.pdf");
        Path arquivo = resolverArquivo(documentRepository.findById(docId).orElseThrow().getFilePath());

        esperarErro(mockMvc.perform(delete("/documents/" + docId)), 403);

        assertTrue(documentRepository.existsById(docId));
        assertTrue(Files.exists(arquivo));
    }

    @Test
    void naoDeveExcluirDocumentoForaDeUnderReview() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Fabio", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("NR-10", false);

        for (DocumentStatus documentStatus : List.of(DocumentStatus.VALID, DocumentStatus.REJECTED, DocumentStatus.EXPIRED)) {
            Long docId = fazerUpload(funcionario.getId(), tipo.getId(), documentStatus.name().toLowerCase() + ".pdf");
            Document doc = documentRepository.findById(docId).orElseThrow();
            doc.setStatus(documentStatus);
            documentRepository.save(doc);
            Path arquivo = resolverArquivo(doc.getFilePath());

            esperarErro(mockMvc.perform(delete("/documents/" + docId)), 403);

            assertTrue(documentRepository.existsById(docId));
            assertTrue(Files.exists(arquivo));
        }
    }

    @Test
    void naoDeveExcluirDocumentoEmRevisaoQuandoJaPossuiHistorico() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Gisele", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("ASO", true);
        Long docId = fazerUpload(funcionario.getId(), tipo.getId(), "aso.pdf");
        Document doc = documentRepository.findById(docId).orElseThrow();
        Path arquivo = resolverArquivo(doc.getFilePath());

        DocumentHistory historico = new DocumentHistory();
        historico.setDocument(doc);
        historico.setStatusAtTime(DocumentStatus.UNDER_REVIEW);
        historico.setObservation("Registro anterior");
        documentHistoryRepository.save(historico);

        esperarErro(mockMvc.perform(delete("/documents/" + docId)), 403);

        assertTrue(documentRepository.existsById(docId));
        assertTrue(Files.exists(arquivo));
    }

    @Test
    void naoDeveApagarArquivoFisicoQuandoTransacaoDeExclusaoFalha() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Henrique", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("ASO", true);
        Long docId = fazerUpload(funcionario.getId(), tipo.getId(), "aso.pdf");
        Path arquivo = resolverArquivo(documentRepository.findById(docId).orElseThrow().getFilePath());

        assertTrue(Files.exists(arquivo));

        assertThrows(RuntimeException.class, () -> transactionTemplate.executeWithoutResult(status -> {
            documentService.deleteDocument(docId);
            documentRepository.flush();
            // Mesmo após o DELETE enviado ao banco, o arquivo permanece até o commit
            assertTrue(Files.exists(arquivo));
            throw new RuntimeException("Falha simulada antes do commit");
        }));

        // Após o rollback, o registro no banco e o arquivo físico permanecem íntegros
        assertTrue(documentRepository.existsById(docId));
        assertTrue(Files.exists(arquivo));
    }

    @Test
    void deveCriarNovoDocumentoNoReenvioMantendoORejeitadoEHomologarAoAprovarONovo() throws Exception {
        PartnerEmployee funcionario = criarFuncionario("Igor", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        DocumentType tipo = criarTipo("ASO", true);

        Long docRejeitadoId = fazerUpload(funcionario.getId(), tipo.getId(), "aso-v1.pdf");

        enviar(HttpMethod.PATCH, "/documents/" + docRejeitadoId + "/status",
                Map.of("status", "REJECTED", "observation", "Foto cortada"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.observation").value("Foto cortada"));

        // Reenvio do mesmo tipo para o mesmo funcionário cria outro documento
        Long docNovoId = fazerUpload(funcionario.getId(), tipo.getId(), "aso-v2.pdf");
        assertNotEquals(docRejeitadoId, docNovoId);

        MvcResult listaResult = mockMvc.perform(get("/documents/employee/" + funcionario.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.id == " + docRejeitadoId + ")].status", hasItem("REJECTED")))
                .andExpect(jsonPath("$[?(@.id == " + docRejeitadoId + ")].observation", hasItem("Foto cortada")))
                .andExpect(jsonPath("$[?(@.id == " + docNovoId + ")].status", hasItem("UNDER_REVIEW")))
                .andReturn();

        JsonNode documentos = objectMapper.readTree(listaResult.getResponse().getContentAsString());
        for (JsonNode item : documentos) {
            if (item.get("id").asLong() == docNovoId) {
                assertTrue(item.has("observation"));
                assertTrue(item.get("observation").isNull());
            }
        }

        // Aprovar o novo documento homologa o funcionário mantendo o documento rejeitado preservado
        enviar(HttpMethod.PATCH, "/documents/" + docNovoId + "/status",
                Map.of("status", "VALID", "observation", "Novo envio aprovado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALID"))
                .andExpect(jsonPath("$.observation").value("Novo envio aprovado"));

        assertEquals(EmployeeStatus.HOMOLOGATED,
                partnerEmployeeRepository.findById(funcionario.getId()).orElseThrow().getStatus());
        assertEquals(DocumentStatus.REJECTED,
                documentRepository.findById(docRejeitadoId).orElseThrow().getStatus());
        assertEquals(DocumentStatus.VALID,
                documentRepository.findById(docNovoId).orElseThrow().getStatus());
    }

    private Long fazerUpload(Long employeeId, Long typeId, String nomeArquivo) throws Exception {
        MockMultipartFile arquivo = new MockMultipartFile(
                "file", nomeArquivo, MediaType.APPLICATION_PDF_VALUE, "conteudo pdf".getBytes());

        MvcResult resultado = mockMvc.perform(multipart("/documents/upload")
                        .file(arquivo)
                        .param("employeeId", employeeId.toString())
                        .param("typeId", typeId.toString()))
                .andExpect(status().isCreated())
                .andReturn();

        Long id = objectMapper.readTree(resultado.getResponse().getContentAsString()).get("id").asLong();
        Document salvo = documentRepository.findById(id).orElseThrow();
        if (salvo.getFilePath() != null) {
            arquivosCriados.add(resolverArquivo(salvo.getFilePath()));
        }
        return id;
    }

    private Path resolverArquivo(String filePath) {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve(filePath).normalize();
    }
}
