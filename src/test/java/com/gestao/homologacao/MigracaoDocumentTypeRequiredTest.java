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

import java.util.List;
import java.util.Map;

/** Aplica a V3 sobre um schema separado que parou na V2 e testa a conversão de nulos e o NOT NULL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MigracaoDocumentTypeRequiredTest {

    private static final String SCHEMA = "migracao_doctype";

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
        return flyway("3").info().current().getVersion().getVersion();
    }

    private void inserir(String name, Boolean required) {
        jdbcTemplate.update("insert into " + SCHEMA + ".document_types (name, required) values (?, ?)", name, required);
    }

    @AfterEach
    void removerSchema() {
        jdbcTemplate.execute("drop schema if exists " + SCHEMA + " cascade");
    }

    @Test
    void deveConverterRequiredNuloParaTrueEManterValoresExistentes() {
        flyway("2").migrate();

        inserir("Doc Com Null", null);
        inserir("Doc Obrigatorio", true);
        inserir("Doc Opcional", false);

        flyway("3").migrate();

        Assertions.assertEquals("3", versaoAplicada());

        List<Map<String, Object>> tipos = jdbcTemplate.queryForList(
                "select name, required from " + SCHEMA + ".document_types order by name");

        Assertions.assertEquals(3, tipos.size());
        for (Map<String, Object> tipo : tipos) {
            String name = (String) tipo.get("name");
            Boolean req = (Boolean) tipo.get("required");
            if ("Doc Com Null".equals(name) || "Doc Obrigatorio".equals(name)) {
                Assertions.assertEquals(Boolean.TRUE, req, "Deveria ser true para: " + name);
            } else if ("Doc Opcional".equals(name)) {
                Assertions.assertEquals(Boolean.FALSE, req, "Deveria ser false para: " + name);
            }
        }
    }

    @Test
    void naoDevePermitirInserirRequiredNuloAposMigracaoV3() {
        flyway("3").migrate();

        Assertions.assertThrows(Exception.class, () -> inserir("Invalido", null));
    }
}
