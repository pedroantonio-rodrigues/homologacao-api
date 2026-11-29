package com.gestao.homologacao;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * PostgreSQL descartável usado pelos testes de integração.
 * Todo teste com {@code @SpringBootTest} deve importar esta classe.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    // Mesma versão do ambiente de desenvolvimento
    private static final String IMAGEM_POSTGRES = "postgres:18.2-alpine";

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>(IMAGEM_POSTGRES);
    }

}
