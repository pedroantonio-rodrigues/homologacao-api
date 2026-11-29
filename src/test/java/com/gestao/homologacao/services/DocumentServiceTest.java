package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.DocumentResponseDTO;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentHistory;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.exceptions.FileStorageException;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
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
    void devePermitirTransicaoDeUnderReviewParaValidBloqueandoAntesDeCarregarDocumento() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentResponseDTO resposta = documentService.updateStatus(1L, DocumentStatus.VALID, "Documento conferido");

        assertEquals("VALID", resposta.getStatus());
        assertEquals("Documento conferido", resposta.getObservation());
        assertEquals(DocumentStatus.VALID, doc.getStatus());
        assertEquals("Documento conferido", doc.getObservation());

        InOrder ordem = inOrder(documentRepository, partnerEmployeeService);
        ordem.verify(documentRepository).findEmployeeProjectionById(1L);
        ordem.verify(partnerEmployeeService).lockForStatusDecision(10L);
        ordem.verify(documentRepository).findByIdForUpdate(1L);
        ordem.verify(partnerEmployeeService).checkHomologation(10L);

        ArgumentCaptor<DocumentHistory> captor = ArgumentCaptor.forClass(DocumentHistory.class);
        verify(documentHistoryRepository).save(captor.capture());
        assertEquals(DocumentStatus.VALID, captor.getValue().getStatusAtTime());
        assertEquals("Documento conferido", captor.getValue().getObservation());
        assertEquals(doc, captor.getValue().getDocument());
    }

    @Test
    void devePermitirTransicaoDeUnderReviewParaRejected() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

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
        configurarBuscaComBloqueio(doc);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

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
        configurarBuscaComBloqueio(doc);

        assertThrows(BlockedActionException.class,
                () -> documentService.updateStatus(1L, novoStatus, "Nova observação"));

        assertEquals(statusAtual, doc.getStatus());
        assertEquals("Observação original", doc.getObservation());
        verify(documentRepository, never()).save(any());
        verify(documentRepository, never()).saveAndFlush(any());
        verifyNoInteractions(documentHistoryRepository);
        verify(partnerEmployeeService, never()).checkHomologation(any());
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
    void deveExcluirDocumentoEmRevisaoSemHistoricoReavaliarEApenasApagarArquivoAposCommit() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            documentService.deleteDocument(1L);

            verify(documentRepository).delete(doc);
            verify(documentRepository).flush();
            verify(partnerEmployeeService).checkHomologation(10L);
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
    void devePropagarFalhaDaReavaliacaoNaRevisaoENaExclusaoSemApagarArquivoFisico() {
        Document docRevisao = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(docRevisao);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new IllegalStateException("Falha simulada na reavaliação"))
                .when(partnerEmployeeService).checkHomologation(10L);

        assertThrows(IllegalStateException.class,
                () -> documentService.updateStatus(1L, DocumentStatus.VALID, "Conferido"));

        Document docExclusao = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(docExclusao);
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThrows(IllegalStateException.class, () -> documentService.deleteDocument(1L));

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(fileStorageService, never()).delete(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void naoDeveApagarArquivoQuandoTransacaoNaoFazCommit() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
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
    void deveFalharSemApagarArquivoQuandoExclusaoOcorreSemSincronizacaoDeTransacao() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> documentService.deleteDocument(1L));

        verify(fileStorageService, never()).delete(any());
        verify(partnerEmployeeService, never()).checkHomologation(any());
    }

    @Test
    void naoDevePropagarExcecaoQuandoFalhaAoRemoverArquivoFisicoAposCommit() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);
        doThrow(new FileStorageException("Falha simulada ao remover arquivo"))
                .when(fileStorageService).delete("uuid-aso.pdf");

        TransactionSynchronizationManager.initSynchronization();
        try {
            documentService.deleteDocument(1L);

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                assertDoesNotThrow(sync::afterCommit);
            }

            verify(fileStorageService).delete("uuid-aso.pdf");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void naoDeveLancarNullPointerQuandoDocumentoAntigoNaoPossuiFuncionario() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        doc.setEmployee(null);
        doc.setDocumentType(null);
        configurarBuscaComBloqueio(doc);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentResponseDTO resposta = documentService.updateStatus(1L, DocumentStatus.VALID, null);
        assertEquals("VALID", resposta.getStatus());
        verify(partnerEmployeeService).lockTypesForStatusDecision();
        verify(partnerEmployeeService, never()).checkHomologation(any());

        Document docParaExcluir = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.PENDING_DOCUMENTS);
        docParaExcluir.setEmployee(null);
        docParaExcluir.setDocumentType(null);
        configurarBuscaComBloqueio(docParaExcluir);
        when(documentHistoryRepository.existsByDocumentId(1L)).thenReturn(false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertDoesNotThrow(() -> documentService.deleteDocument(1L));
            verify(partnerEmployeeService, never()).checkHomologation(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void naoDeveExcluirDocumentoDeFuncionarioHomologado() {
        Document doc = criarDocumento(DocumentStatus.UNDER_REVIEW, EmployeeStatus.HOMOLOGATED);
        configurarBuscaComBloqueio(doc);

        assertThrows(BlockedActionException.class, () -> documentService.deleteDocument(1L));

        verify(documentRepository, never()).delete(any());
        verifyNoInteractions(fileStorageService);
    }

    @ParameterizedTest
    @MethodSource("statusBloqueadosParaExclusao")
    void naoDeveExcluirDocumentoForaDeUnderReview(DocumentStatus status) {
        Document doc = criarDocumento(status, EmployeeStatus.PENDING_DOCUMENTS);
        configurarBuscaComBloqueio(doc);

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
        configurarBuscaComBloqueio(doc);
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

    private void configurarBuscaComBloqueio(Document doc) {
        Long docId = doc.getId();
        Long employeeId = doc.getEmployee() != null ? doc.getEmployee().getId() : null;
        DocumentRepository.DocumentEmployeeProjection projecao = new DocumentRepository.DocumentEmployeeProjection() {
            @Override
            public Long getId() {
                return docId;
            }

            @Override
            public Long getEmployeeId() {
                return employeeId;
            }
        };
        when(documentRepository.findEmployeeProjectionById(docId)).thenReturn(Optional.of(projecao));
        when(documentRepository.findByIdForUpdate(docId)).thenReturn(Optional.of(doc));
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
