package com.gestao.homologacao;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.CoreMigrationType;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class FlywayBancoVazioTest {

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PostgreSQLContainer<?> postgres;

    @Test
    void deveCriarOSchemaDeUmBancoVazioSomenteComFlywayEValidacaoDoHibernate() {
        // O contexto só sobe se o Hibernate validar o schema criado pelas migrações
        Assertions.assertEquals("validate", environment.getProperty("spring.jpa.hibernate.ddl-auto"));

        MigrationInfo[] aplicadas = flyway.info().applied();
        Assertions.assertTrue(aplicadas.length > 0, "Nenhuma migração aplicada");
        Assertions.assertEquals("1", aplicadas[0].getVersion().getVersion());
        // Banco vazio: a V1 foi executada de fato, e não apenas marcada como baseline
        Assertions.assertEquals(CoreMigrationType.SQL, aplicadas[0].getType());
        Assertions.assertEquals(0, flyway.info().pending().length);

        List<String> tabelas = jdbcTemplate.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'", String.class);
        Assertions.assertTrue(tabelas.containsAll(List.of(
                "partners", "partner_employees", "partner_employee_history",
                "documents", "document_history", "document_types")), "Tabelas encontradas: " + tabelas);
    }

    @Test
    void naoDeveUsarOutroBancoAlemDoContainer() throws SQLException {
        try (Connection conexao = dataSource.getConnection()) {
            Assertions.assertEquals(postgres.getJdbcUrl(), conexao.getMetaData().getURL());
        }
    }
}
