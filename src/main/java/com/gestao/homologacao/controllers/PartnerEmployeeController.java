package com.gestao.homologacao.controllers;

import com.gestao.homologacao.dto.EmployeeApprovalRequestDTO;
import com.gestao.homologacao.dto.EmployeeReactivationRequestDTO;
import com.gestao.homologacao.dto.PageResponseDTO;
import com.gestao.homologacao.dto.PartnerEmployeeRequestDTO;
import com.gestao.homologacao.dto.PartnerEmployeeResponseDTO;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.services.PartnerEmployeeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Tag(name = "Funcionários", description = "Endpoints para gerenciamento de funcionários de parceiros")
@CrossOrigin(origins = "http://localhost:5173")
public class PartnerEmployeeController {

    private final PartnerEmployeeService partnerEmployeeService;

    public PartnerEmployeeController(PartnerEmployeeService partnerEmployeeService) {
        this.partnerEmployeeService = partnerEmployeeService;
    }

    @PostMapping("/partners/{partnerId}/employees")
    public ResponseEntity<PartnerEmployeeResponseDTO> create(@PathVariable Long partnerId,
                                                             @RequestBody @Valid PartnerEmployeeRequestDTO dto){
        // A lógica de negócio agora é delegada para o Service
        PartnerEmployeeResponseDTO createdEmployee = partnerEmployeeService.createEmployee(partnerId, dto);
        return ResponseEntity.ok(createdEmployee);
    }

    // End point para filtrar os funcionarios com a documentação pendente
    @GetMapping("/employees/pending-review")
    public ResponseEntity<List<PartnerEmployeeResponseDTO>> getPendingReview() {
        return ResponseEntity.ok(partnerEmployeeService.getPendingEmployees());
    }

    @GetMapping("/employees")
    public ResponseEntity<PageResponseDTO<PartnerEmployeeResponseDTO>> list(
            @RequestParam(required = false) EmployeeStatus status,
            @ParameterObject @PageableDefault(size = 20, sort = "id") Pageable pageable) {
        return ResponseEntity.ok(partnerEmployeeService.list(status, pageable));
    }

    @Operation(summary = "Busca um funcionário por ID", description = "Retorna os detalhes completos de um único funcionário, incluindo seus documentos e histórico.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Funcionário encontrado com sucesso"),
            @ApiResponse(responseCode = "404", description = "Funcionário não encontrado para o ID fornecido")
    })
    @GetMapping("/employees/{id}")
    public ResponseEntity<PartnerEmployeeResponseDTO> findById(
            @Parameter(description = "ID do funcionário a ser buscado", required = true) @PathVariable Long id) {
        return ResponseEntity.ok(partnerEmployeeService.findById(id));
    }

    @PatchMapping("/employees/{id}/status")
    public ResponseEntity<PartnerEmployeeResponseDTO> updateStatus(
            @PathVariable Long id,
            @RequestBody @Valid EmployeeApprovalRequestDTO dto) {

        // Chama o serviço de atualizar o status do funcionario
        PartnerEmployeeResponseDTO response = partnerEmployeeService.updateStatus(id, dto);

        return ResponseEntity.ok(response);
    }

    @Operation(summary = "Reativa um funcionário inativo", description = "Reativa um funcionário com status INACTIVE, definindo o status como HOMOLOGATED ou PENDING_DOCUMENTS conforme a elegibilidade documental.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Funcionário reativado com sucesso"),
            @ApiResponse(responseCode = "400", description = "Dados de entrada inválidos"),
            @ApiResponse(responseCode = "403", description = "Funcionário não está inativo"),
            @ApiResponse(responseCode = "404", description = "Funcionário não encontrado")
    })
    @PostMapping("/employees/{id}/reactivation")
    public ResponseEntity<PartnerEmployeeResponseDTO> reactivate(
            @PathVariable Long id,
            @RequestBody(required = false) @Valid EmployeeReactivationRequestDTO dto) {
        return ResponseEntity.ok(partnerEmployeeService.reactivate(id, dto));
    }

}
