package com.gestao.homologacao.repositories;

import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.EmployeeStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PartnerEmployeeRepository extends JpaRepository<PartnerEmployee, Long> {


    // Metodo para encontrar o funcionario do parceiro pelo id
    List<PartnerEmployee> findByPartnerId(Long partnerId);

    // Metodo para encontar o funcionario do parceiro pelo numero do CPF
    Optional<PartnerEmployee> findByCpf(String cpf);

    // Metodo para econtrar os funcionarios do parceiro pelo status.
    // Somente o parceiro (relação para um) é buscado junto: coleções não combinam com paginação
    @EntityGraph(attributePaths = "partner")
    Page<PartnerEmployee> findByStatus(EmployeeStatus status, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = "partner")
    Page<PartnerEmployee> findAll(Pageable pageable);

    @Query("SELECT DISTINCT e FROM PartnerEmployee e JOIN e.documents d WHERE d.status = 'UNDER_REVIEW'")
    List<PartnerEmployee> findEmployeesWithPendingDocuments();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM PartnerEmployee e WHERE e.id = :id")
    Optional<PartnerEmployee> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM PartnerEmployee e ORDER BY e.id ASC")
    List<PartnerEmployee> findAllOrderByIdForUpdate();

}
