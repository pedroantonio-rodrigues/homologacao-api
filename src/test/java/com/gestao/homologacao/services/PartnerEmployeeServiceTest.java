package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.EmployeeApprovalRequestDTO;
import com.gestao.homologacao.dto.EmployeeReactivationRequestDTO;
import com.gestao.homologacao.dto.PartnerEmployeeResponseDTO;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.exceptions.BlockedActionException;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import com.gestao.homologacao.repositories.PartnerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartnerEmployeeServiceTest {

    @Mock
    private PartnerEmployeeRepository partnerEmployeeRepository;

    @Mock
    private DocumentTypeRepository documentTypeRepository;

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private PartnerRepository partnerRepository;

    private PartnerEmployeeService partnerEmployeeService;

    @BeforeEach
    void setUp() {
        partnerEmployeeService = new PartnerEmployeeService(
                partnerEmployeeRepository,
                documentTypeRepository,
                documentRepository,
                partnerRepository
        );
    }

    @Test
    void devePromoverPendingDocumentsQuandoTodosTiposObrigatoriosEstaoValidos() {
        PartnerEmployee employee = criarFuncionario(1L, EmployeeStatus.PENDING_DOCUMENTS);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(employee));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L, 20L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(1L)).thenReturn(Set.of(10L, 20L));
        when(partnerEmployeeRepository.save(any(PartnerEmployee.class))).thenAnswer(inv -> inv.getArgument(0));

        partnerEmployeeService.checkHomologation(1L);

        assertEquals(EmployeeStatus.HOMOLOGATED, employee.getStatus());
        assertEquals(1, employee.getPartnerEmployeeHistories().size());
        assertEquals(EmployeeStatus.PENDING_DOCUMENTS, employee.getPartnerEmployeeHistories().get(0).getOldStatus());
        assertEquals(EmployeeStatus.HOMOLOGATED, employee.getPartnerEmployeeHistories().get(0).getNewStatus());
        assertNotNull(employee.getPartnerEmployeeHistories().get(0).getObservation());
    }

    @Test
    void naoDeveConsiderarElegivelQuandoNaoHaTiposObrigatorios() {
        PartnerEmployee homologado = criarFuncionario(1L, EmployeeStatus.HOMOLOGATED);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(homologado));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of());
        when(partnerEmployeeRepository.save(any(PartnerEmployee.class))).thenAnswer(inv -> inv.getArgument(0));

        partnerEmployeeService.checkHomologation(1L);

        assertEquals(EmployeeStatus.PENDING_DOCUMENTS, homologado.getStatus());
        assertEquals(1, homologado.getPartnerEmployeeHistories().size());
        verify(documentRepository, never()).findValidDocumentTypeIdsByEmployeeId(any());
    }

    @Test
    void inativoNuncaDeveMudarSozinhoNemGerarHistorico() {
        PartnerEmployee inativo = criarFuncionario(1L, EmployeeStatus.INACTIVE);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(inativo));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L));

        partnerEmployeeService.checkHomologation(1L);

        assertEquals(EmployeeStatus.INACTIVE, inativo.getStatus());
        assertEquals(0, inativo.getPartnerEmployeeHistories().size());
        verify(partnerEmployeeRepository, never()).save(any());
    }

    @Test
    void deveBloquearTabelaDeTiposAntesDeBloquearFuncionariosEmOrdemDeIdNaReavaliacaoEmLote() {
        PartnerEmployee emp1 = criarFuncionario(1L, EmployeeStatus.ACTIVE);
        PartnerEmployee emp2 = criarFuncionario(2L, EmployeeStatus.HOMOLOGATED);
        when(partnerEmployeeRepository.findAllOrderByIdForUpdate()).thenReturn(List.of(emp1, emp2));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(1L)).thenReturn(Set.of(10L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(2L)).thenReturn(Set.of());
        when(partnerEmployeeRepository.save(any(PartnerEmployee.class))).thenAnswer(inv -> inv.getArgument(0));

        partnerEmployeeService.reevaluateAllEmployees();

        InOrder ordem = inOrder(documentTypeRepository, partnerEmployeeRepository);
        ordem.verify(documentTypeRepository).lockInShareMode();
        ordem.verify(partnerEmployeeRepository).findAllOrderByIdForUpdate();

        // emp1 permanece ACTIVE sem histórico; emp2 cai para PENDING_DOCUMENTS com histórico
        assertEquals(EmployeeStatus.ACTIVE, emp1.getStatus());
        assertEquals(0, emp1.getPartnerEmployeeHistories().size());
        assertEquals(EmployeeStatus.PENDING_DOCUMENTS, emp2.getStatus());
        assertEquals(1, emp2.getPartnerEmployeeHistories().size());
    }

    @Test
    void deveRecusarAtivacaoSeHomologadoNaoEstiverMaisElegivelSemAlterarNada() {
        PartnerEmployee homologado = criarFuncionario(1L, EmployeeStatus.HOMOLOGATED);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(homologado));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(1L)).thenReturn(Set.of());

        EmployeeApprovalRequestDTO dto = new EmployeeApprovalRequestDTO();
        dto.setStatus(EmployeeStatus.ACTIVE);

        assertThrows(BlockedActionException.class, () -> partnerEmployeeService.updateStatus(1L, dto));

        assertEquals(EmployeeStatus.HOMOLOGATED, homologado.getStatus());
        assertEquals(0, homologado.getPartnerEmployeeHistories().size());
        verify(partnerEmployeeRepository, never()).save(any());
    }

    @Test
    void deveReativarInativoConformeElegibilidade() {
        PartnerEmployee inativo = criarFuncionario(1L, EmployeeStatus.INACTIVE);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(inativo));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(1L)).thenReturn(Set.of(10L));
        when(partnerEmployeeRepository.save(any(PartnerEmployee.class))).thenAnswer(inv -> inv.getArgument(0));

        EmployeeReactivationRequestDTO dto = new EmployeeReactivationRequestDTO();
        dto.setObservation("Reativação contratual");

        PartnerEmployeeResponseDTO resposta = partnerEmployeeService.reactivate(1L, dto);

        assertEquals("HOMOLOGATED", resposta.getStatus());
        assertEquals("Reativação contratual", resposta.getObservation());
        assertEquals(1, inativo.getPartnerEmployeeHistories().size());
        assertEquals(EmployeeStatus.INACTIVE, inativo.getPartnerEmployeeHistories().get(0).getOldStatus());
        assertEquals(EmployeeStatus.HOMOLOGATED, inativo.getPartnerEmployeeHistories().get(0).getNewStatus());
    }

    @Test
    void deveUsarMotivoPadraoNoPatchENaReativacaoQuandoObservacaoForNulaOuEmBranco() {
        PartnerEmployee employee = criarFuncionario(1L, EmployeeStatus.HOMOLOGATED);
        when(partnerEmployeeRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(employee));
        when(documentTypeRepository.findRequiredIds()).thenReturn(List.of(10L));
        when(documentRepository.findValidDocumentTypeIdsByEmployeeId(1L)).thenReturn(Set.of(10L));
        when(partnerEmployeeRepository.save(any(PartnerEmployee.class))).thenAnswer(inv -> inv.getArgument(0));

        EmployeeApprovalRequestDTO ativacao = new EmployeeApprovalRequestDTO();
        ativacao.setStatus(EmployeeStatus.ACTIVE);
        ativacao.setObservation("   ");
        PartnerEmployeeResponseDTO respAtivacao = partnerEmployeeService.updateStatus(1L, ativacao);
        assertEquals("Ativação manual do funcionário", respAtivacao.getObservation());
        assertEquals("Ativação manual do funcionário", employee.getObservation());
        assertEquals("Ativação manual do funcionário", employee.getPartnerEmployeeHistories().get(0).getObservation());

        EmployeeApprovalRequestDTO inativacao = new EmployeeApprovalRequestDTO();
        inativacao.setStatus(EmployeeStatus.INACTIVE);
        inativacao.setObservation(null);
        PartnerEmployeeResponseDTO respInativacao = partnerEmployeeService.updateStatus(1L, inativacao);
        assertEquals("Inativação manual do funcionário", respInativacao.getObservation());
        assertEquals("Inativação manual do funcionário", employee.getObservation());
        assertEquals("Inativação manual do funcionário", employee.getPartnerEmployeeHistories().get(1).getObservation());

        EmployeeReactivationRequestDTO reativacaoEmBranco = new EmployeeReactivationRequestDTO();
        reativacaoEmBranco.setObservation(" \t ");
        PartnerEmployeeResponseDTO respReativacao = partnerEmployeeService.reactivate(1L, reativacaoEmBranco);
        assertEquals("Reativação manual do funcionário", respReativacao.getObservation());
        assertEquals("Reativação manual do funcionário", employee.getObservation());
        assertEquals("Reativação manual do funcionário", employee.getPartnerEmployeeHistories().get(2).getObservation());
    }

    private PartnerEmployee criarFuncionario(Long id, EmployeeStatus status) {
        PartnerEmployee employee = new PartnerEmployee();
        employee.setId(id);
        employee.setName("Funcionário " + id);
        employee.setCpf("52998224725");
        employee.setStatus(status);
        return employee;
    }
}
