package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.DocumentResponseDTO;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentHistory;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.repositories.DocumentHistoryRepository;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private DocumentHistoryRepository documentHistoryRepository;

    @Mock
    private DocumentTypeRepository documentTypeRepository;

    @Mock
    private PartnerEmployeeRepository partnerEmployeeRepository;

    @Mock
    private FileStorageService fileStorageService;

    @Mock
    private PartnerEmployeeService partnerEmployeeService;

    private DocumentService documentService;

    @BeforeEach
    void setUp() {
        documentService = new DocumentService(
                documentRepository,
                documentHistoryRepository,
                documentTypeRepository,
                partnerEmployeeRepository,
                fileStorageService,
                partnerEmployeeService
        );
    }

    @Test
    void devePermitirTransicaoDeUnderReviewParaValid() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentRepository.save(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentResponseDTO resposta = documentService.updateStatus(1L, DocumentStatus.VALID, "Documento conferido");

        assertEquals("VALID", resposta.getStatus());
        assertEquals("Documento conferido", resposta.getObservation());
        assertEquals(DocumentStatus.VALID, doc.getStatus());
        assertEquals("Documento conferido", doc.getObservation());

        ArgumentCaptor<DocumentHistory> captor = ArgumentCaptor.forClass(DocumentHistory.class);
        verify(documentHistoryRepository).save(captor.capture());
        assertEquals(DocumentStatus.VALID, captor.getValue().getStatusAtTime());
        assertEquals("Documento conferido", captor.getValue().getObservation());
        assertEquals(doc, captor.getValue().getDocument());

        verify(partnerEmployeeService).checkHomologation(10L);
    }

    @Test
    void devePermitirTransicaoDeUnderReviewParaRejected() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentRepository.save(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentResponseDTO resposta = documentService.updateStatus(1L, DocumentStatus.REJECTED, "Arquivo ilegível");

        assertEquals("REJECTED", resposta.getStatus());
        assertEquals("Arquivo ilegível", resposta.getObservation());

        ArgumentCaptor<DocumentHistory> captor = ArgumentCaptor.forClass(DocumentHistory.class);
        verify(documentHistoryRepository).save(captor.capture());
        assertEquals(DocumentStatus.REJECTED, captor.getValue().getStatusAtTime());
        assertEquals("Arquivo ilegível", captor.getValue().getObservation());

        verify(partnerEmployeeService).checkHomologation(10L);
    }

    @Test
    void devePermitirTransicaoDeValidParaRejected() {
        Document doc = criarDocumento(DocumentStatus.VALID, EmployeeStatus.PENDING_DOCUMENTS);
        doc.setObservation("Aprovado anteriormente");
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentRepository.save(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentResponseDTO resposta = documentService.updateStatus(1L, DocumentStatus.REJECTED, "Inconsistência encontrada");

        assertEquals("REJECTED", resposta.getStatus());
        assertEquals("Inconsistência encontrada", resposta.getObservation());

        ArgumentCaptor<DocumentHistory> captor = ArgumentCaptor.forClass(DocumentHistory.class);
        verify(documentHistoryRepository).save(captor.capture());
        assertEquals(DocumentStatus.REJECTED, captor.getValue().getStatusAtTime());
        assertEquals("Inconsistência encontrada", captor.getValue().getObservation());

        verify(partnerEmployeeService).checkHomologation(10L);
    }

    @ParameterizedTest
    @MethodSource("transicoesProibidas")
    void naoDevePermitirTransicaoProibidaNemGravarHistorico(DocumentStatus statusAtual, DocumentStatus novoStatus) {
        Document doc = criarDocumento(statusAtual, EmployeeStatus.PENDING_DOCUMENTS);
        doc.setObservation("Observação original");
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));

        assertThrows(BlockedActionException.class,
                () -> documentService.updateStatus(1L, novoStatus, "Nova observação"));

        assertEquals(statusAtual, doc.getStatus());
        assertEquals("Observação original", doc.getObservation());
        verify(documentRepository, never()).save(any());
        verifyNoInteractions(documentHistoryRepository);
        verifyNoInteractions(partnerEmployeeService);
    }

    static Stream<Arguments> transicoesProibidas() {
        return Stream.of(
                Arguments.of(DocumentStatus.UNDER_REVIEW, DocumentStatus.UNDER_REVIEW),
                Arguments.of(DocumentStatus.UNDER_REVIEW, DocumentStatus.EXPIRED),
                Arguments.of(DocumentStatus.VALID, DocumentStatus.VALID),
                Arguments.of(DocumentStatus.VALID, DocumentStatus.UNDER_REVIEW),
                Arguments.of(DocumentStatus.VALID, DocumentStatus.EXPIRED),
                Arguments.of(DocumentStatus.REJECTED, DocumentStatus.VALID),
                Arguments.of(DocumentStatus.REJECTED, DocumentStatus.REJECTED),
                Arguments.of(DocumentStatus.REJECTED, DocumentStatus.UNDER_REVIEW),
                Arguments.of(DocumentStatus.REJECTED, DocumentStatus.EXPIRED),
                Arguments.of(DocumentStatus.EXPIRED, DocumentStatus.VALID),
                Arguments.of(DocumentStatus.EXPIRED, DocumentStatus.REJECTED),
                Arguments.of(DocumentStatus.EXPIRED, DocumentStatus.UNDER_REVIEW),
                Arguments.of(DocumentStatus.EXPIRED, DocumentStatus.EXPIRED),
                Arguments.of(null, DocumentStatus.VALID),
                Arguments.of(DocumentStatus.UNDER_REVIEW, null)
        );
    }

    @Test
    void deveExcluirDocumentoEmRevisaoSemHistoricoEApenasApagarArquivoAposCommit() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            documentService.deleteDocument(1L);

            verify(documentRepository).delete(doc);
            // Antes do commit, o arquivo físico não deve ser removido
            verify(fileStorageService, never()).delete(any());

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }

            verify(fileStorageService).delete("uuid-aso.pdf");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void naoDeveApagarArquivoQuandoTransacaoNaoFazCommit() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            documentService.deleteDocument(1L);

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }

            verify(fileStorageService, never()).delete(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void naoDeveExcluirDocumentoDeFuncionarioHomologado() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.HOMOLOGATED);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));

        assertThrows(BlockedActionException.class, () -> documentService.deleteDocument(1L));

        verify(documentRepository, never()).delete(any());
        verifyNoInteractions(fileStorageService);
    }

    @ParameterizedTest
    @MethodSource("statusBloqueadosParaExclusao")
    void naoDeveExcluirDocumentoForaDeUnderReview(DocumentStatus status) {
        Document doc = criarDocumento(status, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));

        assertThrows(BlockedActionException.class, () -> documentService.deleteDocument(1L));

        verify(documentRepository, never()).delete(any());
        verifyNoInteractions(fileStorageService);
    }

    static Stream<Arguments> statusBloqueadosParaExclusao() {
        return Stream.of(
                Arguments.of(DocumentStatus.VALID),
                Arguments.of(DocumentStatus.REJECTED),
                Arguments.of(DocumentStatus.EXPIRED),
                Arguments.of((DocumentStatus) null)
        );
    }

    @Test
    void naoDeveExcluirDocumentoEmRevisaoQuandoJaPossuiHistorico() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(doc));
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(true);

        assertThrows(BlockedActionException.class, () -> documentService.deleteDocument(1L));

        verify(documentRepository, never()).delete(any());
        verifyNoInteractions(fileStorageService);
    }

    @Test
    void deveExporObservacaoNoDtoDeDocumento() {
        Document doc = criarDocumento(DocumentStatus.REJECTED, EmployeeStatus.PENDING_DOCUMENTS);
        doc.setObservation("Falta assinatura do médico");

        DocumentResponseDTO dto = documentService.convertToResponseDTO(doc);

        assertEquals(1L, dto.getId());
        assertEquals("aso.pdf", dto.getFileName());
        assertEquals("REJECTED", dto.getStatus());
        assertEquals("ASO", dto.getTypeName());
        assertEquals("Falta assinatura do médico", dto.getObservation());
        assertEquals(doc.getUploadDate(), dto.getUploadDate());
    }

    private Document criarDocumento(DocumentStatus docStatus, EmployeeStatus employeeStatus) {
        PartnerEmployee employee = new PartnerEmployee();
        employee.setId(10L);
        employee.setName("João Silva");
        employee.setStatus(employeeStatus);

        DocumentType type = new DocumentType();
        type.setId(20L);
        type.setName("ASO");
        type.setRequired(true);

        Document doc = new Document();
        doc.setId(1L);
        doc.setFileName("aso.pdf");
        doc.setFilePath("uuid-aso.pdf");
        doc.setStatus(docStatus);
        doc.setEmployee(employee);
        doc.setDocumentType(type);
        doc.setUploadDate(LocalDateTime.of(2026, 11, 29, 10, 0));
        return doc;
    }
}
