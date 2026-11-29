package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.DocumentTypeRequestDTO;
import com.gestao.homologacao.dto.DocumentTypeResponseDTO;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class DocumentTypeService {

    private final DocumentTypeRepository documentTypeRepository;
    private final DocumentRepository documentRepository;
    private final PartnerEmployeeService partnerEmployeeService;

    public DocumentTypeService(DocumentTypeRepository documentTypeRepository,
                               DocumentRepository documentRepository,
                               PartnerEmployeeService partnerEmployeeService) {
        this.documentTypeRepository = documentTypeRepository;
        this.documentRepository = documentRepository;
        this.partnerEmployeeService = partnerEmployeeService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DocumentTypeResponseDTO create(DocumentTypeRequestDTO dto) {
        documentTypeRepository.lockInExclusiveMode();

        DocumentType documentType = new DocumentType();
        documentType.setName(dto.getName());
        documentType.setRequired(dto.getRequired());

        DocumentType saved = documentTypeRepository.saveAndFlush(documentType);
        partnerEmployeeService.reevaluateAllEmployees();
        return convertToResponseDTO(saved);
    }

    @Transactional(readOnly = true)
    public List<DocumentTypeResponseDTO> listAll() {
        return documentTypeRepository.findAll().stream()
                .map(this::convertToResponseDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public DocumentTypeResponseDTO findById(Long id) {
        DocumentType type = documentTypeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de documento não encontrado com o ID: " + id));
        return convertToResponseDTO(type);
    }

    @Transactional(readOnly = true)
    public List<DocumentTypeResponseDTO> getRequiredTypes() {
        return documentTypeRepository.findAll().stream()
                .filter(type -> Boolean.TRUE.equals(type.getRequired()))
                .map(this::convertToResponseDTO)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        documentTypeRepository.lockInExclusiveMode();

        if (!documentTypeRepository.existsById(id)) {
            throw new ResourceNotFoundException("Tipo de documento não encontrado com o ID: " + id);
        }

        if (documentRepository.existsByDocumentTypeId(id)) {
            throw new BlockedActionException("Não é possível excluir um tipo de documento que possui documentos vinculados.");
        }

        documentTypeRepository.deleteById(id);
        documentTypeRepository.flush();
        partnerEmployeeService.reevaluateAllEmployees();
    }

    public DocumentTypeResponseDTO convertToResponseDTO(DocumentType entity) {
        DocumentTypeResponseDTO dto = new DocumentTypeResponseDTO();
        dto.setId(entity.getId());
        dto.setName(entity.getName());
        dto.setRequired(entity.getRequired());
        return dto;
    }
}
