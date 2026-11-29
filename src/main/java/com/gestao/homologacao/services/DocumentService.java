package com.gestao.homologacao.services;


import com.gestao.homologacao.dto.DocumentDownload;
import com.gestao.homologacao.dto.DocumentResponseDTO;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentHistory;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.exceptions.FileNotFoundException;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.DocumentHistoryRepository;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Service
public class DocumentService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentRepository documentRepository;
    private final DocumentHistoryRepository documentHistoryRepository;
    private final DocumentTypeRepository documentTypeRepository;
    private final PartnerEmployeeRepository partnerEmployeeRepository;
    private final FileStorageService fileStorageService;
    private final PartnerEmployeeService partnerEmployeeService;

    public DocumentService(DocumentRepository documentRepository,
                           DocumentHistoryRepository documentHistoryRepository,
                           DocumentTypeRepository documentTypeRepository,
                           PartnerEmployeeRepository partnerEmployeeRepository,
                           FileStorageService fileStorageService,
                           PartnerEmployeeService partnerEmployeeService) {
        this.documentRepository = documentRepository;
        this.documentHistoryRepository = documentHistoryRepository;
        this.documentTypeRepository = documentTypeRepository;
        this.partnerEmployeeRepository = partnerEmployeeRepository;
        this.fileStorageService = fileStorageService;
        this.partnerEmployeeService = partnerEmployeeService;
    }

    @Transactional
    public DocumentResponseDTO uploadDocument(Long employeeId, Long typeId, MultipartFile file) {
        PartnerEmployee employee = partnerEmployeeRepository.findById(employeeId)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + employeeId));

        DocumentType type = documentTypeRepository.findById(typeId)
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de documento não encontrado com o ID: " + typeId));

        // Salva o arquivo físico (nome único gerado) e preserva o nome original
        String storedFileName = fileStorageService.save(file);

        Document doc = new Document();
        doc.setFileName(StringUtils.cleanPath(file.getOriginalFilename())); // nome original, para exibição/download
        doc.setFilePath(storedFileName); // nome único no disco
        doc.setStatus(DocumentStatus.UNDER_REVIEW); // Envia o documento para a revisão
        doc.setEmployee(employee);
        doc.setDocumentType(type);

        Document saved = documentRepository.save(doc);
        return convertToResponseDTO(saved);
    }

    @Transactional(readOnly = true)
    public List<DocumentResponseDTO> getDocumentsByEmployee(Long employeeId) {
        return documentRepository.findByEmployeeId(employeeId).stream()
                .map(DocumentResponseDTO::from)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DocumentResponseDTO updateStatus(Long id, DocumentStatus status, String observation) {
        DocumentRepository.DocumentEmployeeProjection projection = documentRepository.findEmployeeProjectionById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        if (projection.getEmployeeId() != null) {
            partnerEmployeeService.lockForStatusDecision(projection.getEmployeeId());
        } else {
            partnerEmployeeService.lockTypesForStatusDecision();
        }

        Document doc = documentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        validateStatusTransition(doc.getStatus(), status);

        doc.setStatus(status);
        doc.setObservation(observation);
        Document saved = documentRepository.saveAndFlush(doc);

        // Registra a mudança no histórico do documento
        DocumentHistory log = new DocumentHistory();
        log.setDocument(saved);
        log.setStatusAtTime(status);
        log.setObservation(observation);
        documentHistoryRepository.save(log);

        // Reavalia a elegibilidade do funcionário na mesma transação
        if (saved.getEmployee() != null && saved.getEmployee().getId() != null) {
            partnerEmployeeService.checkHomologation(saved.getEmployee().getId());
        }

        return DocumentResponseDTO.from(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteDocument(Long id) {
        DocumentRepository.DocumentEmployeeProjection projection = documentRepository.findEmployeeProjectionById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        if (projection.getEmployeeId() != null) {
            partnerEmployeeService.lockForStatusDecision(projection.getEmployeeId());
        } else {
            partnerEmployeeService.lockTypesForStatusDecision();
        }

        Document doc = documentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        if (doc.getEmployee() != null && doc.getEmployee().getStatus() == EmployeeStatus.HOMOLOGATED) {
            throw new BlockedActionException("Ação Bloqueada: Não é possível remover documentos de um funcionário já HOMOLOGADO.");
        }

        if (doc.getStatus() != DocumentStatus.UNDER_REVIEW) {
            throw new BlockedActionException("Ação Bloqueada: Somente documentos em revisão (UNDER_REVIEW) podem ser removidos.");
        }

        if (documentHistoryRepository.existsByDocumentId(doc.getId())) {
            throw new BlockedActionException("Ação Bloqueada: Não é possível remover um documento que já possui histórico de revisão.");
        }

        Long docId = doc.getId();
        Long employeeId = doc.getEmployee() != null ? doc.getEmployee().getId() : null;
        String filePath = doc.getFilePath();

        if (doc.getEmployee() != null
                && org.hibernate.Hibernate.isInitialized(doc.getEmployee().getDocuments())
                && doc.getEmployee().getDocuments() != null) {
            doc.getEmployee().getDocuments().remove(doc);
        }

        documentRepository.delete(doc);
        documentRepository.flush();
        deleteFileAfterCommit(docId, filePath);

        if (employeeId != null) {
            partnerEmployeeService.checkHomologation(employeeId);
        }
    }

    public DocumentDownload loadDocumentForDownload(Long id) {
        Document doc = documentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        if (doc.getFilePath() == null) {
            throw new FileNotFoundException("Arquivo não encontrado para o documento com o ID: " + id);
        }

        Resource resource = fileStorageService.loadFile(doc.getFilePath());
        String contentType = fileStorageService.getContentType(doc.getFilePath());

        // Documentos antigos podem não ter o nome original: usa o nome do arquivo armazenado
        String fileName = doc.getFileName() != null ? doc.getFileName() : resource.getFilename();

        return new DocumentDownload(resource, fileName, contentType);
    }

    public DocumentResponseDTO convertToResponseDTO(Document doc) {
        return DocumentResponseDTO.from(doc);
    }

    private void validateStatusTransition(DocumentStatus currentStatus, DocumentStatus newStatus) {
        if (currentStatus == null || newStatus == null) {
            throw new BlockedActionException("Transição de status de documento não permitida.");
        }
        if (currentStatus == newStatus) {
            throw new BlockedActionException("O documento já está com o status " + currentStatus + ".");
        }
        boolean allowed = (currentStatus == DocumentStatus.UNDER_REVIEW
                && (newStatus == DocumentStatus.VALID || newStatus == DocumentStatus.REJECTED))
                || (currentStatus == DocumentStatus.VALID && newStatus == DocumentStatus.REJECTED);

        if (!allowed) {
            throw new BlockedActionException(
                    "Transição de status não permitida: não é possível alterar um documento de "
                            + currentStatus + " para " + newStatus + ".");
        }
    }

    // Remove o arquivo físico apenas após o commit da transação, evitando perda de arquivo em caso de rollback
    private void deleteFileAfterCommit(Long documentId, String filePath) {
        if (filePath == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException(
                    "A sincronização de transação deve estar ativa para agendar a exclusão do arquivo físico.");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    fileStorageService.delete(filePath);
                } catch (RuntimeException ex) {
                    logger.error("Falha ao remover o arquivo físico '{}' após a exclusão do documento {}.",
                            filePath, documentId, ex);
                }
            }
        });
    }
}
