package com.gestao.homologacao.repositories;

import com.gestao.homologacao.entities.Partner;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PartnerRepository extends JpaRepository<Partner, Long> {


    Optional<Partner> findByCnpj( String cnpj);

    // Mesma expressão do índice único uk_partners_cnpj: reconhece CNPJs antigos gravados com máscara
    @Query(value = """
            select exists (
                select 1 from partners
                where nullif(upper(regexp_replace(cnpj, '[^0-9A-Za-z]', '', 'g')), '') = :cnpj)
            """, nativeQuery = true)
    boolean existsByNormalizedCnpj(@Param("cnpj") String cnpj);
}
