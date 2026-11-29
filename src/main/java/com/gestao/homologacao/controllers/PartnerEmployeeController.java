package com.gestao.homologacao.controllers;

import com.gestao.homologacao.dto.EmployeeApprovalRequestDTO;
import com.gestao.homologacao.dto.PartnerEmployeeRequestDTO;
import com.gestao.homologacao.dto.PartnerEmployeeResponseDTO;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import com.gestao.homologacao.repositories.PartnerRepository;
import com.gestao.homologacao.services.PartnerEmployeeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/employees")
@Tag(name = "Funcionários", description = "Endpoints para gerenciamento de funcionários de parceiros")
@CrossOrigin(origins = "http://localhost:5173")
public class PartnerEmployeeController {

    @Autowired
    private PartnerEmployeeRepository partnerEmployeeRepository;

    @Autowired
    private PartnerEmployeeService partnerEmployeeService;

    @Autowired
    private PartnerRepository partnerRepository;


    @PostMapping("/{partnerId}")
    public ResponseEntity<PartnerEmployeeResponseDTO> create(@PathVariable Long partnerId,
                                                             @RequestBody @Valid PartnerEmployeeRequestDTO dto){
        // A lógica de negócio agora é delegada para o Service
        PartnerEmployeeResponseDTO createdEmployee = partnerEmployeeService.createEmployee(partnerId, dto);
        return ResponseEntity.ok(createdEmployee);
    }

    // End point para filtrar os funcionarios com a documentação pendente
    @GetMapping("/pending-review")
    public ResponseEntity<List<PartnerEmployeeResponseDTO>> getPendingReview() {
        return ResponseEntity.ok(partnerEmployeeService.getPendingEmployees());
    }

    @GetMapping
    public ResponseEntity<List<PartnerEmployeeResponseDTO>> list(@RequestParam(required = false)EmployeeStatus status) {
        List<PartnerEmployee> employees;
        if (status != null) {
            employees = partnerEmployeeRepository.findByStatus(status);
        } else {
            employees = partnerEmployeeRepository.findAll();
        }

        List<PartnerEmployeeResponseDTO> dtos = employees.stream()
                .map(partnerEmployeeService::convertToResponseDTO)
                .toList();
        return ResponseEntity.ok(dtos);
    }

    @Operation(summary = "Busca um funcionário por ID", description = "Retorna os detalhes completos de um único funcionário, incluindo seus documentos e histórico.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Funcionário encontrado com sucesso"),
            @ApiResponse(responseCode = "404", description = "Funcionário não encontrado para o ID fornecido")
    })
    @GetMapping("/{id}")
    public ResponseEntity<PartnerEmployeeResponseDTO> findById(
            @Parameter(description = "ID do funcionário a ser buscado", required = true) @PathVariable Long id) {
        PartnerEmployee employee = partnerEmployeeRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Funcionário não encontrado com o ID: " + id));
        return ResponseEntity.ok(partnerEmployeeService.convertToResponseDTO(employee));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<PartnerEmployeeResponseDTO> updateStatus(
            @PathVariable Long id,
            @RequestBody @Valid EmployeeApprovalRequestDTO dto) {

        // Chama o serviço de atualizar o status do funcionario
        PartnerEmployeeResponseDTO response = partnerEmployeeService.updateStatus(id, dto);

        return ResponseEntity.ok(response);
    }


}
