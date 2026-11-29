package com.gestao.homologacao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.enums.PartnerStatus;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import com.gestao.homologacao.repositories.PartnerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base dos testes que passam pela API. Sem {@code @Transactional}, para que as transações se comportem
 * como na aplicação; por isso as tabelas são esvaziadas antes e depois de cada teste.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
abstract class ApiIntegrationTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected PartnerRepository partnerRepository;

    @Autowired
    protected PartnerEmployeeRepository partnerEmployeeRepository;

    @Autowired
    protected DocumentTypeRepository documentTypeRepository;

    @Autowired
    protected DocumentRepository documentRepository;

    @BeforeEach
    @AfterEach
    void limparBanco() {
        jdbcTemplate.execute("truncate table document_history, documents, partner_employee_history, "
                + "partner_employees, partners, document_types restart identity cascade");
    }

    protected ResultActions enviar(HttpMethod metodo, String rota, String json) throws Exception {
        return mockMvc.perform(request(metodo, rota).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected ResultActions enviar(HttpMethod metodo, String rota, Map<?, ?> corpo) throws Exception {
        return enviar(metodo, rota, objectMapper.writeValueAsString(corpo));
    }

    /** Confere o status HTTP e o formato ApiError. */
    protected ResultActions esperarErro(ResultActions resultado, int codigo) throws Exception {
        return resultado.andExpect(status().is(codigo))
                .andExpect(jsonPath("$.status").value(codigo))
                .andExpect(jsonPath("$.timestamp", notNullValue()))
                .andExpect(jsonPath("$.error", notNullValue()))
                .andExpect(jsonPath("$.message", notNullValue()));
    }

    /** Confere o erro 400 apontando somente o campo informado. */
    protected void esperarErroNoCampo(ResultActions resultado, String campo) throws Exception {
        esperarErro(resultado, 400)
                .andExpect(jsonPath("$.fields[0].field").value(campo))
                .andExpect(jsonPath("$.fields[0].message", notNullValue()))
                .andExpect(jsonPath("$.fields[*].field").value(everyItem(is(campo))));
    }

    protected Partner criarParceiro(String cnpj) {
        Partner partner = new Partner();
        partner.setCompanyName("Parceiro " + cnpj);
        partner.setCnpj(cnpj);
        partner.setPartnerStatus(PartnerStatus.PENDING);
        return partnerRepository.save(partner);
    }

    protected PartnerEmployee criarFuncionario(String nome, String cpf, EmployeeStatus statusInicial) {
        PartnerEmployee employee = new PartnerEmployee();
        employee.setName(nome);
        employee.setCpf(cpf);
        employee.setStatus(statusInicial);
        return partnerEmployeeRepository.save(employee);
    }

    protected DocumentType criarTipo(String nome, boolean obrigatorio) {
        DocumentType type = new DocumentType();
        type.setName(nome);
        type.setRequired(obrigatorio);
        return documentTypeRepository.save(type);
    }

    protected Document criarDocumento(PartnerEmployee employee, DocumentType type, DocumentStatus statusInicial) {
        Document document = new Document();
        document.setEmployee(employee);
        document.setDocumentType(type);
        document.setStatus(statusInicial);
        document.setFileName("arquivo.pdf");
        document.setFilePath("inexistente.pdf");
        return documentRepository.save(document);
    }

    protected int contar(String tabela) {
        return jdbcTemplate.queryForObject("select count(*) from " + tabela, Integer.class);
    }

    protected List<Map<String, Object>> linhas(String sql) {
        return jdbcTemplate.queryForList(sql);
    }
}
