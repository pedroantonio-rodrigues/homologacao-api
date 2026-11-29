package com.gestao.homologacao;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** Aplica a V2 sobre um schema separado que parou na V1 e já tem dados. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MigracaoCnpjUnicoTest {

    private static final String SCHEMA = "migracao_cnpj";

    @Autowired
    private PostgreSQLContainer<?> postgres;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Flyway flyway(String versaoFinal) {
        return Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .schemas(SCHEMA)
                .target(versaoFinal)
                .load();
    }

    private String versaoAplicada() {
        return flyway("2").info().current().getVersion().getVersion();
    }

    private void inserir(String cnpj) {
        jdbcTemplate.update("insert into " + SCHEMA + ".partners (cnpj) values (?)", cnpj);
    }

    private int parceiros() {
        return jdbcTemplate.queryForObject("select count(*) from " + SCHEMA + ".partners", Integer.class);
    }

    @AfterEach
    void removerSchema() {
        jdbcTemplate.execute("drop schema if exists " + SCHEMA + " cascade");
    }

    @Test
    void deveFalharSemApagarLinhasQuandoHouverCnpjRepetidoEAplicarDepoisDaCorrecao() {
        flyway("1").migrate();
        inserir("11.222.333/0001-81");
        inserir("11222333000181");

        Assertions.assertThrows(FlywayException.class, () -> flyway("2").migrate());

        Assertions.assertEquals(2, parceiros());
        Assertions.assertEquals("1", versaoAplicada());

        // Correção manual de um dos cadastros
        jdbcTemplate.update("update " + SCHEMA + ".partners set cnpj = '12345678000195' where cnpj = '11222333000181'");
        flyway("2").migrate();

        Assertions.assertEquals("2", versaoAplicada());
        Assertions.assertEquals(2, parceiros());
    }

    @Test
    void deveManterDadosAntigosInvalidosNulosEEmBranco() {
        flyway("1").migrate();
        inserir("12.345.678/0001-99");
        inserir(null);
        inserir(null);
        inserir("");
        inserir("-");

        flyway("2").migrate();

        Assertions.assertEquals("2", versaoAplicada());
        Assertions.assertEquals(5, parceiros());
    }
}
