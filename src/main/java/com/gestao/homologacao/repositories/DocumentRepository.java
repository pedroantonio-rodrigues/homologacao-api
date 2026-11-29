package com.gestao.homologacao.repositories;

import com.gestao.homologacao.entities.Document;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocumentRepository extends JpaRepository<Document, Long>{

    List<Document> findByEmployeeId(Long employeeId);

    boolean existsByDocumentTypeId(Long documentTypeId);

}
