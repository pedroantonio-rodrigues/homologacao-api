package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaginationTest extends ApiIntegrationTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    /**
     * Funcionários com dois documentos e dois registros de histórico cada, para garantir que as coleções
     * não distorçam as páginas. Os ids pares terminam como INACTIVE e os nomes ficam na ordem inversa.
     */
    private void criarFuncionariosCompletos(int quantidade) throws Exception {
        Partner partner = criarParceiro("11222333000181");
        DocumentType aso = criarTipo("ASO", true);
        DocumentType nr10 = criarTipo("NR-10", true);
        for (int i = 1; i <= quantidade; i++) {
            PartnerEmployee employee = criarFuncionario("Funcionario " + (char) ('Z' - i),
                    "cpf-" + i, EmployeeStatus.PENDING_DOCUMENTS);
            employee.setPartner(partner);
            partnerEmployeeRepository.save(employee);
            if (i % 2 == 0) {
                criarDocumento(employee, aso, DocumentStatus.VALID);
                Document docNr10 = criarDocumento(employee, nr10, DocumentStatus.UNDER_REVIEW);
                enviar(HttpMethod.PATCH, "/documents/" + docNr10.getId() + "/status", Map.of("status", "VALID"))
                        .andExpect(status().isOk());
                enviar(HttpMethod.PATCH, "/employees/" + employee.getId() + "/status", Map.of("status", "INACTIVE"))
                        .andExpect(status().isOk());
            } else {
                criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);
                criarDocumento(employee, nr10, DocumentStatus.UNDER_REVIEW);
                enviar(HttpMethod.PATCH, "/employees/" + employee.getId() + "/status", Map.of("status", "INACTIVE"))
                        .andExpect(status().isOk());
                enviar(HttpMethod.POST, "/employees/" + employee.getId() + "/reactivation", Map.of())
                        .andExpect(status().isOk());
            }
        }
    }

    @Test
    void devePaginarFuncionariosEmFormatoEstavelOrdenadosPorId() throws Exception {
        criarFuncionariosCompletos(5);

        mockMvc.perform(get("/employees").param("size", "2").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys()", containsInAnyOrder(
                        "content", "page", "size", "totalElements", "totalPages")))
                .andExpect(jsonPath("$.content[*].id", contains(3, 4)))
                .andExpect(jsonPath("$.content[0].documents", hasSize(2)))
                .andExpect(jsonPath("$.content[0].histories", hasSize(2)))
                .andExpect(jsonPath("$.content[0].partnerName").value("Parceiro 11222333000181"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3));
    }

    @Test
    void deveFiltrarPorStatusEOrdenarPeloCampoPedido() throws Exception {
        criarFuncionariosCompletos(5);

        mockMvc.perform(get("/employees").param("status", "INACTIVE").param("sort", "id,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", contains(4, 2)))
                .andExpect(jsonPath("$.totalElements").value(2));
        mockMvc.perform(get("/employees").param("sort", "name"))
                .andExpect(jsonPath("$.content[*].id", contains(5, 4, 3, 2, 1)));
        // Empate no campo pedido é resolvido pelo id
        mockMvc.perform(get("/employees").param("sort", "position"))
                .andExpect(jsonPath("$.content[*].id", contains(1, 2, 3, 4, 5)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "name", "cpf", "position", "status"})
    void deveAceitarOsCamposDeOrdenacaoDeFuncionario(String campo) throws Exception {
        mockMvc.perform(get("/employees").param("sort", campo + ",desc")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "companyName", "cnpj", "partnerStatus", "createdAt"})
    void deveAceitarOsCamposDeOrdenacaoDeParceiro(String campo) throws Exception {
        mockMvc.perform(get("/partners").param("sort", campo + ",desc")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"inexistente", "partner.cnpj", "documents.id", "employees", "id;drop table partners",
            "lower(name)"})
    void deveResponder400ParaOrdenacaoNaoPermitida(String sort) throws Exception {
        esperarErro(mockMvc.perform(get("/employees").param("sort", sort)), 400);
        esperarErro(mockMvc.perform(get("/partners").param("sort", sort)), 400);
    }

    @Test
    void deveResponder400ParaPaginaForaDoLimite() throws Exception {
        esperarErro(mockMvc.perform(get("/employees").param("page", "2147483647").param("size", "100")), 400);
    }

    @Test
    void devePaginarParceirosComPadraoDeVinteELimiteDeCem() throws Exception {
        jdbcTemplate.execute("insert into partners (company_name, cnpj, partner_status) "
                + "select 'Parceiro ' || n, 'antigo-' || n, 'PENDING' from generate_series(1, 101) n");

        mockMvc.perform(get("/partners"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(20)))
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.content[19].id").value(20))
                .andExpect(jsonPath("$.totalElements").value(101));
        mockMvc.perform(get("/partners").param("size", "100000"))
                .andExpect(jsonPath("$.content", hasSize(100)))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void naoDeveFazerUmaConsultaPorFuncionarioDaPagina() throws Exception {
        criarFuncionariosCompletos(8);
        Statistics estatisticas = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();

        mockMvc.perform(get("/employees")).andExpect(jsonPath("$.content", hasSize(8)));

        long consultas = estatisticas.getPrepareStatementCount();
        estatisticas.setStatisticsEnabled(false);
        Assertions.assertTrue(consultas > 0 && consultas <= 5, "Consultas executadas: " + consultas);
    }

    @Test
    void deveContinuarLendoDadosAntigosInvalidos() throws Exception {
        jdbcTemplate.execute("insert into partners (company_name, cnpj, partner_status) "
                + "values ('Antiga', '12.345.678/0001-99', 'PENDING')");
        jdbcTemplate.execute("insert into partner_employees (name, cpf, status, partner_id) "
                + "values ('Antigo', '123.456.789-00', 'HOMOLOGATED', 1)");
        jdbcTemplate.execute("insert into documents (file_path, status, employee_id) "
                + "values ('uploads/antigo.pdf', 'VALID', 1)");

        mockMvc.perform(get("/partners"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].cnpj").value("12.345.678/0001-99"))
                .andExpect(jsonPath("$.content[0].createdAt", nullValue()));
        for (String rota : new String[]{"/employees", "/employees?status=HOMOLOGATED"}) {
            mockMvc.perform(get(rota))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].cpf").value("123.456.789-00"))
                    .andExpect(jsonPath("$.content[0].position", nullValue()))
                    .andExpect(jsonPath("$.content[0].documents[0].fileName", nullValue()))
                    .andExpect(jsonPath("$.content[0].documents[0].typeName", nullValue()));
        }
        mockMvc.perform(get("/employees/1")).andExpect(status().isOk());
        mockMvc.perform(get("/documents/employee/1")).andExpect(status().isOk());
    }
}
