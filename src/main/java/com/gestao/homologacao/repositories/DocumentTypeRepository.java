package com.gestao.homologacao.repositories;

import com.gestao.homologacao.entities.DocumentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocumentTypeRepository extends JpaRepository<DocumentType, Long> {

    @Query("SELECT dt.id FROM DocumentType dt WHERE dt.required = true")
    List<Long> findRequiredIds();

    @Modifying
    @Query(value = "LOCK TABLE document_types IN SHARE MODE", nativeQuery = true)
    void lockInShareMode();

    @Modifying
    @Query(value = "LOCK TABLE document_types IN SHARE ROW EXCLUSIVE MODE", nativeQuery = true)
    void lockInExclusiveMode();

}
