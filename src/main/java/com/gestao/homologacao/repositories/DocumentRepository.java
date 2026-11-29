package com.gestao.homologacao.repositories;

import com.gestao.homologacao.entities.Document;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface DocumentRepository extends JpaRepository<Document, Long> {

    interface DocumentEmployeeProjection {
        Long getId();
        Long getEmployeeId();
    }

    List<Document> findByEmployeeId(Long employeeId);

    boolean existsByDocumentTypeId(Long documentTypeId);

    @Query("SELECT d.id AS id, e.id AS employeeId FROM Document d LEFT JOIN d.employee e WHERE d.id = :id")
    Optional<DocumentEmployeeProjection> findEmployeeProjectionById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Document d WHERE d.id = :id")
    Optional<Document> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT DISTINCT dt.id FROM Document d JOIN d.documentType dt " +
           "WHERE d.employee.id = :employeeId " +
           "AND d.status = com.gestao.homologacao.enums.DocumentStatus.VALID")
    Set<Long> findValidDocumentTypeIdsByEmployeeId(@Param("employeeId") Long employeeId);

}
