package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.*;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.entities.PartnerEmployeeHistory;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import com.gestao.homologacao.repositories.PartnerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class PartnerEmployeeService {

    private static final Logger logger = LoggerFactory.getLogger(PartnerEmployeeService.class);

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final String DEFAULT_ACTIVATION_REASON = "Ativação manual do funcionário";
    private static final String DEFAULT_INACTIVATION_REASON = "Inativação manual do funcionário";
    private static final String DEFAULT_REACTIVATION_REASON = "Reativação manual do funcionário";

    private static final List<String> SORTABLE_FIELDS = List.of("id", "name", "cpf", "position", "status");

    private final PartnerEmployeeRepository partnerEmployeeRepository;
    private final DocumentTypeRepository documentTypeRepository;
    private final DocumentRepository documentRepository;
    private final PartnerRepository partnerRepository;

    public PartnerEmployeeService(PartnerEmployeeRepository partnerEmployeeRepository,
                                  DocumentTypeRepository documentTypeRepository,
                                  DocumentRepository documentRepository,
                                  PartnerRepository partnerRepository) {
        this.partnerEmployeeRepository = partnerEmployeeRepository;
        this.documentTypeRepository = documentTypeRepository;
        this.documentRepository = documentRepository;
        this.partnerRepository = partnerRepository;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void lockTypesForStatusDecision() {
        documentTypeRepository.lockInShareMode();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PartnerEmployee lockForStatusDecision(Long employeeId) {
        documentTypeRepository.lockInShareMode();
        return partnerEmployeeRepository.findByIdForUpdate(employeeId)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + employeeId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void checkHomologation(Long employeeId) {
        PartnerEmployee employee = lockForStatusDecision(employeeId);
        List<Long> requiredTypeIds = documentTypeRepository.findRequiredIds();
        evaluateEmployeeStatus(employee, requiredTypeIds);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reevaluateAllEmployees() {
        documentTypeRepository.lockInShareMode();
        List<PartnerEmployee> employees = partnerEmployeeRepository.findAllOrderByIdForUpdate();
        List<Long> requiredTypeIds = documentTypeRepository.findRequiredIds();
        for (PartnerEmployee employee : employees) {
            evaluateEmployeeStatus(employee, requiredTypeIds);
        }
    }

    private void evaluateEmployeeStatus(PartnerEmployee employee, List<Long> requiredTypeIds) {
        EmployeeStatus currentStatus = employee.getStatus();
        if (currentStatus == null || currentStatus == EmployeeStatus.INACTIVE) {
            return;
        }

        EmployeeStatus statusByEligibility = resolveStatusByEligibility(employee.getId(), requiredTypeIds);
        String today = LocalDateTime.now().format(DATE_FORMATTER);

        if (currentStatus == EmployeeStatus.PENDING_DOCUMENTS
                && statusByEligibility == EmployeeStatus.HOMOLOGATED) {
            String reason = "Homologação automatica: documentos obrigatórios validados em " + today;
            changeStatus(employee, EmployeeStatus.HOMOLOGATED, reason);
            logger.info("Funcionário {} homologado automaticamente.", employee.getId());
        } else if ((currentStatus == EmployeeStatus.HOMOLOGATED || currentStatus == EmployeeStatus.ACTIVE)
                && statusByEligibility == EmployeeStatus.PENDING_DOCUMENTS) {
            String reason = "Reavaliação automática: documentação obrigatória pendente em " + today;
            changeStatus(employee, EmployeeStatus.PENDING_DOCUMENTS, reason);
            logger.info("Funcionário {} retornou para PENDING_DOCUMENTS após reavaliação.", employee.getId());
        }
    }

    private EmployeeStatus resolveStatusByEligibility(Long employeeId, List<Long> requiredTypeIds) {
        if (employeeId == null || requiredTypeIds == null || requiredTypeIds.isEmpty()) {
            return EmployeeStatus.PENDING_DOCUMENTS;
        }
        Set<Long> validTypeIds = documentRepository.findValidDocumentTypeIdsByEmployeeId(employeeId);
        boolean eligible = validTypeIds != null && validTypeIds.containsAll(requiredTypeIds);
        return eligible ? EmployeeStatus.HOMOLOGATED : EmployeeStatus.PENDING_DOCUMENTS;
    }

    private PartnerEmployee changeStatus(PartnerEmployee employee, EmployeeStatus newStatus, String observation) {
        EmployeeStatus oldStatus = employee.getStatus();
        if (oldStatus == newStatus) {
            return employee;
        }

        String effectiveObservation = resolveObservation(observation, "Alteração de status para " + newStatus);

        PartnerEmployeeHistory history = new PartnerEmployeeHistory();
        history.setOldStatus(oldStatus);
        history.setNewStatus(newStatus);
        history.setChangeDate(LocalDateTime.now());
        history.setObservation(effectiveObservation);
        history.setPartnerEmployee(employee);

        if (employee.getPartnerEmployeeHistories() == null) {
            employee.setPartnerEmployeeHistories(new ArrayList<>());
        }
        employee.getPartnerEmployeeHistories().add(history);

        employee.setStatus(newStatus);
        employee.setObservation(effectiveObservation);

        return partnerEmployeeRepository.save(employee);
    }

    private String resolveObservation(String observation, String defaultReason) {
        if (observation == null || observation.isBlank()) {
            return defaultReason;
        }
        return observation;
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
                    .map(DocumentResponseDTO::from)
                    .toList();
            dto.setDocuments(docDTOs);
        }
        return dto;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PartnerEmployeeResponseDTO updateStatus(Long id, EmployeeApprovalRequestDTO dto) {
        PartnerEmployee employee = lockForStatusDecision(id);

        EmployeeStatus targetStatus = dto != null ? dto.getStatus() : null;
        if (targetStatus == null) {
            throw new BlockedActionException("O status do funcionário deve ser informado.");
        }

        if (targetStatus == employee.getStatus()) {
            throw new BlockedActionException("O funcionário já está com o status " + employee.getStatus() + ".");
        }

        if (targetStatus == EmployeeStatus.HOMOLOGATED || targetStatus == EmployeeStatus.PENDING_DOCUMENTS) {
            throw new BlockedActionException(
                    "Não é permitido alterar manualmente o status do funcionário para " + targetStatus + ".");
        }

        if (targetStatus == EmployeeStatus.ACTIVE) {
            if (employee.getStatus() != EmployeeStatus.HOMOLOGATED) {
                throw new BlockedActionException("Não é possível ativar um funcionário que não foi homologado.");
            }
            List<Long> requiredTypeIds = documentTypeRepository.findRequiredIds();
            if (resolveStatusByEligibility(employee.getId(), requiredTypeIds) != EmployeeStatus.HOMOLOGATED) {
                throw new BlockedActionException(
                        "Não é possível ativar o funcionário: documentação obrigatória pendente ou inválida.");
            }
        }

        String defaultReason = targetStatus == EmployeeStatus.ACTIVE
                ? DEFAULT_ACTIVATION_REASON
                : DEFAULT_INACTIVATION_REASON;
        String reason = resolveObservation(dto.getObservation(), defaultReason);

        PartnerEmployee savedEmployee = changeStatus(employee, targetStatus, reason);
        return convertToResponseDTO(savedEmployee);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PartnerEmployeeResponseDTO reactivate(Long id, EmployeeReactivationRequestDTO dto) {
        PartnerEmployee employee = lockForStatusDecision(id);

        if (employee.getStatus() != EmployeeStatus.INACTIVE) {
            throw new BlockedActionException("Apenas funcionários com status INACTIVE podem ser reativados.");
        }

        List<Long> requiredTypeIds = documentTypeRepository.findRequiredIds();
        EmployeeStatus targetStatus = resolveStatusByEligibility(employee.getId(), requiredTypeIds);
        String rawObservation = dto != null ? dto.getObservation() : null;
        String reason = resolveObservation(rawObservation, DEFAULT_REACTIVATION_REASON);

        PartnerEmployee savedEmployee = changeStatus(employee, targetStatus, reason);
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
    @Transactional(readOnly = true)
    public PageResponseDTO<PartnerEmployeeResponseDTO> list(EmployeeStatus status, Pageable pageable) {
        Pageable validated = PageRequests.validate(pageable, SORTABLE_FIELDS);
        Page<PartnerEmployee> employees = status != null
                ? partnerEmployeeRepository.findByStatus(status, validated)
                : partnerEmployeeRepository.findAll(validated);

        return PageResponseDTO.from(employees.map(this::convertToResponseDTO));
    }

    @Transactional(readOnly = true)
    public PartnerEmployeeResponseDTO findById(Long id) {
        PartnerEmployee employee = partnerEmployeeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + id));
        return convertToResponseDTO(employee);
    }

    @Transactional(readOnly = true)
    public List<PartnerEmployeeResponseDTO> getPendingEmployees() {
        List<PartnerEmployee> pendingEmployees = partnerEmployeeRepository.findEmployeesWithPendingDocuments();

        return pendingEmployees.stream()
                .map(this::convertToResponseDTO)
                .toList();
    }
}
