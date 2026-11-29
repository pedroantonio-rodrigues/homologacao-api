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
import jakarta.transaction.Transactional;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Service
public class DocumentService {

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

    public List<DocumentResponseDTO> getDocumentsByEmployee(Long employeeId) {
        return documentRepository.findByEmployeeId(employeeId).stream()
                .map(this::convertToResponseDTO)
                .toList();
    }

    @Transactional
    public DocumentResponseDTO updateStatus(Long id, DocumentStatus status, String observation) {
        Document doc = documentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        doc.setStatus(status);
        doc.setObservation(observation);
        Document saved = documentRepository.save(doc);

        // Registra a mudança no histórico do documento
        DocumentHistory log = new DocumentHistory();
        log.setDocument(saved);
        log.setStatusAtTime(status);
        log.setObservation(observation);
        documentHistoryRepository.save(log);

        // Checa se o funcionário cumpriu todos os documentos obrigatórios
        partnerEmployeeService.checkHomologation(saved.getEmployee().getId());

        return convertToResponseDTO(saved);
    }

    @Transactional
    public void deleteDocument(Long id) {
        Document doc = documentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Documento não encontrado com o ID: " + id));

        if (doc.getEmployee().getStatus() == EmployeeStatus.HOMOLOGATED) {
            throw new BlockedActionException("Ação Bloqueada: Não é possível remover documentos de um funcionário já HOMOLOGADO.");
        }

        documentRepository.delete(doc);
        fileStorageService.delete(doc.getFilePath()); // remove também o arquivo físico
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
        DocumentResponseDTO dto = new DocumentResponseDTO();
        dto.setId(doc.getId());
        dto.setFileName(doc.getFileName());
        dto.setUploadDate(doc.getUploadDate());

        if (doc.getStatus() != null) {
            dto.setStatus(doc.getStatus().toString());
        }
        if (doc.getDocumentType() != null) {
            dto.setTypeName(doc.getDocumentType().getName());
        }
        return dto;
    }
}
