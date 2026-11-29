package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.*;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.entities.PartnerEmployeeHistory;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class PartnerEmployeeService {

    private static final Logger logger = LoggerFactory.getLogger(PartnerEmployeeService.class);

    private static final List<String> SORTABLE_FIELDS = List.of("id", "name", "cpf", "position", "status");

    private final PartnerEmployeeRepository partnerEmployeeRepository;
    private final DocumentTypeRepository documentTypeRepository;
    private final PartnerRepository partnerRepository;

    public PartnerEmployeeService(PartnerEmployeeRepository partnerEmployeeRepository,
                                  DocumentTypeRepository documentTypeRepository,
                                  PartnerRepository partnerRepository) {
        this.partnerEmployeeRepository = partnerEmployeeRepository;
        this.documentTypeRepository = documentTypeRepository;
        this.partnerRepository = partnerRepository;
    }

    @Transactional
    public void checkHomologation(Long employeeId) {

        PartnerEmployee employee = partnerEmployeeRepository.findById(employeeId)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + employeeId));

        // Se ja estiver homologado ou ativo não precisa checar novamente
        if (employee.getStatus() == EmployeeStatus.HOMOLOGATED || employee.getStatus() == EmployeeStatus.ACTIVE) {
            return;
        }

        // Busca dinamicamente os IDs dos tipos de documentos obrigatórios
        List<Long> requiredTypes = documentTypeRepository.findAll().stream()
                .filter(type -> Boolean.TRUE.equals(type.getRequired()))
                .map(DocumentType::getId)
                .collect(Collectors.toList());

        // Se não houver documentos obrigatórios configurados, não faz nada.
        if (requiredTypes.isEmpty()) {
            return;
        }

        // Busca todos os documentos do funcionario
        List<Document> docs = employee.getDocuments();

        // Verifica se existe um documento VALID para cada tipo obrigatorio
        boolean isEligible = requiredTypes.stream().allMatch(typeId ->
                docs.stream().anyMatch(d ->
                        d.getDocumentType().getId().equals(typeId) &&
                                d.getStatus() == DocumentStatus.VALID)
        );

        if (isEligible) {

            java.time.format.DateTimeFormatter formatter = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
            String agora = java.time.LocalDateTime.now().format(formatter);
            String mensagen = "Homologação automatica: Documentos validados em " + agora;

            // Registra no historico do parceiro a mudança automatica
            PartnerEmployeeHistory history = new PartnerEmployeeHistory();
            history.setOldStatus(employee.getStatus());
            history.setNewStatus(EmployeeStatus.HOMOLOGATED);
            history.setChangeDate(LocalDateTime.now());
            history.setObservation(mensagen);
            history.setPartnerEmployee(employee);

            if (employee.getPartnerEmployeeHistories() == null) {
                employee.setPartnerEmployeeHistories(new ArrayList<>());
            }
            employee.getPartnerEmployeeHistories().add(history);

            // Muda o status para homologado e preenche o campo "observation"
            employee.setStatus(EmployeeStatus.HOMOLOGATED);
            employee.setObservation(mensagen);

            partnerEmployeeRepository.save(employee);
            logger.info("Funcionário {} homologado automaticamente.", employeeId);
        }
    }

    public PartnerEmployeeResponseDTO convertToResponseDTO(PartnerEmployee partnerEmployee) {
        PartnerEmployeeResponseDTO dto = new PartnerEmployeeResponseDTO();

        // Dados basicos dos funcionarios
        dto.setId(partnerEmployee.getId());
        dto.setName(partnerEmployee.getName());
        dto.setCpf(partnerEmployee.getCpf());
        dto.setPosition(partnerEmployee.getPosition());
        dto.setObservation(partnerEmployee.getObservation());
        if (partnerEmployee.getStatus() != null) {
            dto.setStatus(partnerEmployee.getStatus().toString());
        }

        // Pegando apenas o nome da empresa parceira
        if (partnerEmployee.getPartner() != null) {
            dto.setPartnerName(partnerEmployee.getPartner().getCompanyName());
        }

        // Mapeando a lista de historicos
        if (partnerEmployee.getPartnerEmployeeHistories() != null) {

            List<PartnerEmployeeHistoryResponseDTO> historyDTOs = partnerEmployee.getPartnerEmployeeHistories()
                    .stream()
                    .map(h -> {
                        PartnerEmployeeHistoryResponseDTO hDto = new PartnerEmployeeHistoryResponseDTO();
                        hDto.setId(h.getId());
                        hDto.setOldStatus(h.getOldStatus());
                        hDto.setNewStatus(h.getNewStatus());
                        hDto.setChangeDate(h.getChangeDate());
                        hDto.setObservation(h.getObservation());

                        return hDto;
                    }).toList();
            dto.setHistories(historyDTOs);
        }

        // Convertendo a lista de entidades Document para a lista de DTOs
        if (partnerEmployee.getDocuments() != null) {
            List<DocumentResponseDTO> docDTOs = partnerEmployee.getDocuments().stream()
                    .map(doc -> {
                        DocumentResponseDTO d = new DocumentResponseDTO();
                        d.setId(doc.getId());
                        d.setFileName(doc.getFileName());
                        if (doc.getStatus() != null) {
                            d.setStatus(doc.getStatus().toString());
                        }
                        if (doc.getDocumentType() != null) {
                            d.setTypeName(doc.getDocumentType().getName()); // nome do tipo de documento
                        }
                        d.setUploadDate(doc.getUploadDate());
                        return d;
                    })
                    .toList();
            dto.setDocuments(docDTOs);
        }
        return dto;
    }

    @Transactional
    public PartnerEmployeeResponseDTO updateStatus(Long id, EmployeeApprovalRequestDTO dto) {
        PartnerEmployee employee = partnerEmployeeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + id));

        // Regra de negocio
        if (dto.getStatus() == EmployeeStatus.ACTIVE && employee.getStatus() != EmployeeStatus.HOMOLOGATED) {
            throw new BlockedActionException("Não é possível ativar um funcionário que não foi homologado.");
        }

        // Cria o registro do historico
        PartnerEmployeeHistory history = new PartnerEmployeeHistory();
        history.setOldStatus(employee.getStatus()); // Como era o status
        history.setNewStatus(dto.getStatus()); // Como vai ser o status
        history.setChangeDate(LocalDateTime.now());
        history.setObservation(dto.getObservation());
        history.setPartnerEmployee(employee);

        // Adiciona o historico na lista do funcionario
        if (employee.getPartnerEmployeeHistories() == null) {
            employee.setPartnerEmployeeHistories(new ArrayList<>());
        }
        employee.getPartnerEmployeeHistories().add(history);

        // Atualiza o status atual do funcionario
        employee.setStatus(dto.getStatus());

        employee.setObservation(dto.getObservation());

        PartnerEmployee savedEmployee = partnerEmployeeRepository.save(employee);
        return convertToResponseDTO(savedEmployee);

    }

    @Transactional
    public PartnerEmployeeResponseDTO createEmployee(Long partnerId, PartnerEmployeeRequestDTO dto) {
        // Converte o DTO em entidade para salvar
        PartnerEmployee employee = new PartnerEmployee();
        employee.setName(dto.getName());
        employee.setCpf(dto.getCpf());
        employee.setPosition(dto.getPosition());
        employee.setStatus(EmployeeStatus.PENDING_DOCUMENTS); // Status de inicio padrão

        PartnerEmployee savedEmployee = partnerRepository.findById(partnerId)
                .map(partner -> {
                    employee.setPartner(partner);
                    return partnerEmployeeRepository.save(employee);
                }).orElseThrow(() -> new ResourceNotFoundException("Partner não encontrado com o ID " + partnerId));

        // Retorna o DTO em vez da entidade
        return convertToResponseDTO(savedEmployee);
    }



    // A conversão para DTO acontece dentro da transação, pois acessa coleções carregadas sob demanda
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public PageResponseDTO<PartnerEmployeeResponseDTO> list(EmployeeStatus status, Pageable pageable) {
        Pageable validated = PageRequests.validate(pageable, SORTABLE_FIELDS);
        Page<PartnerEmployee> employees = status != null
                ? partnerEmployeeRepository.findByStatus(status, validated)
                : partnerEmployeeRepository.findAll(validated);

        return PageResponseDTO.from(employees.map(this::convertToResponseDTO));
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public PartnerEmployeeResponseDTO findById(Long id) {
        PartnerEmployee employee = partnerEmployeeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + id));
        return convertToResponseDTO(employee);
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<PartnerEmployeeResponseDTO> getPendingEmployees() {
        List<PartnerEmployee> pendingEmployees = partnerEmployeeRepository.findEmployeesWithPendingDocuments();

        return pendingEmployees.stream()
                .map(this::convertToResponseDTO)
                .toList();
    }
}
