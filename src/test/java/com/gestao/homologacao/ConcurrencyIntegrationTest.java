package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

/**
 * Testes de concorrência sem {@code @Transactional} (herda {@link ApiIntegrationTest}),
 * usando duas threads sincronizadas por barreira, repetindo cada cenário e limpando o banco.
 */
class ConcurrencyIntegrationTest extends ApiIntegrationTest {

    private static final int REPETICOES = 8;

    @FunctionalInterface
    private interface AcaoHttp {
        int executar() throws Exception;
    }

    private record ResultadoPar(int status1, int status2) {
    }

    private ResultadoPar executarEmParalelo(AcaoHttp acao1, AcaoHttp acao2) throws Exception {
        CyclicBarrier barreira = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> t1 = () -> {
                barreira.await(10, TimeUnit.SECONDS);
                return acao1.executar();
            };
            Callable<Integer> t2 = () -> {
                barreira.await(10, TimeUnit.SECONDS);
                return acao2.executar();
            };
            Future<Integer> f1 = executor.submit(t1);
            Future<Integer> f2 = executor.submit(t2);
            return new ResultadoPar(f1.get(20, TimeUnit.SECONDS), f2.get(20, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void deveHomologarQuandoDoisDocumentosObrigatoriosSaoAprovadosSimultaneamente() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            DocumentType nr35 = criarTipo("NR-35", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
            Document docAso = criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);
            Document docNr35 = criarDocumento(employee, nr35, DocumentStatus.UNDER_REVIEW);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.PATCH, "/documents/" + docAso.getId() + "/status",
                            Map.of("status", "VALID")).andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/documents/" + docNr35.getId() + "/status",
                            Map.of("status", "VALID")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(200, res.status1());
            Assertions.assertEquals(200, res.status2());
            Assertions.assertEquals(2, contar("document_history"));
            Assertions.assertEquals("HOMOLOGATED",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));

            List<Map<String, Object>> hist = linhas("select old_status, new_status from partner_employee_history");
            Assertions.assertEquals(1, hist.size());
            Assertions.assertEquals("PENDING_DOCUMENTS", hist.get(0).get("old_status"));
            Assertions.assertEquals("HOMOLOGATED", hist.get(0).get("new_status"));
        }
    }

    @Test
    void naoDeveLiberarEmValidXRejectedSimultaneosDoMesmoDocumento() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
            Document doc = criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                            Map.of("status", "VALID")).andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                            Map.of("status", "REJECTED", "observation", "Ilegível")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(200, res.status2(), "A rejeição deve ter sucesso em qualquer ordem");
            Assertions.assertTrue(res.status1() == 200 || res.status1() == 403,
                    "Status inesperado na aprovação: " + res.status1());

            Assertions.assertEquals("REJECTED",
                    jdbcTemplate.queryForObject("select status from documents", String.class));
            Assertions.assertEquals("PENDING_DOCUMENTS",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));

            if (res.status1() == 200) {
                // VALID executou antes e REJECTED revogou em seguida
                Assertions.assertEquals(2, contar("document_history"));
                List<Map<String, Object>> hist = linhas(
                        "select old_status, new_status from partner_employee_history order by id");
                Assertions.assertEquals(2, hist.size());
                Assertions.assertEquals("HOMOLOGATED", hist.get(0).get("new_status"));
                Assertions.assertEquals("PENDING_DOCUMENTS", hist.get(1).get("new_status"));
            } else {
                // REJECTED executou antes e VALID foi bloqueado com 403
                Assertions.assertEquals(1, contar("document_history"));
                Assertions.assertEquals(0, contar("partner_employee_history"));
            }
        }
    }

    @Test
    void deveManterConsistenciaEmExclusaoERevisaoSimultaneasDoMesmoDocumento() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            String nomeArquivo = "concorrencia-del-rev-" + i + ".pdf";
            Path arquivo = Path.of("target/test-uploads/" + nomeArquivo);
            Files.createDirectories(arquivo.getParent());
            Files.writeString(arquivo, "conteudo");

            try {
                DocumentType aso = criarTipo("ASO", true);
                PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
                Document doc = criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);
                jdbcTemplate.update("update documents set file_path = ? where id = ?", nomeArquivo, doc.getId());

                boolean aprovarNaRevisao = (i % 2 == 0);
                Map<String, Object> corpoRevisao = aprovarNaRevisao
                        ? Map.of("status", "VALID")
                        : Map.of("status", "REJECTED", "observation", "Rejeitado");

                ResultadoPar res = executarEmParalelo(
                        () -> mockMvc.perform(delete("/documents/" + doc.getId()))
                                .andReturn().getResponse().getStatus(),
                        () -> enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status", corpoRevisao)
                                .andReturn().getResponse().getStatus()
                );

                if (res.status1() == 204) {
                    // Exclusão venceu: revisão deve receber 404, arquivo apagado e funcionário pendente
                    Assertions.assertEquals(404, res.status2());
                    Assertions.assertEquals(0, contar("documents"));
                    Assertions.assertEquals(0, contar("document_history"));
                    Assertions.assertEquals(0, contar("partner_employee_history"));
                    Assertions.assertEquals("PENDING_DOCUMENTS",
                            jdbcTemplate.queryForObject("select status from partner_employees", String.class));
                    Assertions.assertFalse(Files.exists(arquivo));
                } else {
                    // Revisão venceu: exclusão deve receber 403 e preservar o arquivo físico
                    Assertions.assertEquals(403, res.status1());
                    Assertions.assertEquals(200, res.status2());
                    Assertions.assertEquals(1, contar("documents"));
                    Assertions.assertEquals(1, contar("document_history"));
                    Assertions.assertTrue(Files.exists(arquivo));

                    if (aprovarNaRevisao) {
                        Assertions.assertEquals("VALID",
                                jdbcTemplate.queryForObject("select status from documents", String.class));
                        Assertions.assertEquals("HOMOLOGATED",
                                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
                        Assertions.assertEquals(1, contar("partner_employee_history"));
                    } else {
                        Assertions.assertEquals("REJECTED",
                                jdbcTemplate.queryForObject("select status from documents", String.class));
                        Assertions.assertEquals("PENDING_DOCUMENTS",
                                jdbcTemplate.queryForObject("select status from partner_employees", String.class));
                        Assertions.assertEquals(0, contar("partner_employee_history"));
                    }
                }
            } finally {
                Files.deleteIfExists(arquivo);
            }
        }
    }

    @Test
    void naoDeveDeixarAtivoEmAtivacaoERejeicaoSimultaneas() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.HOMOLOGATED);
            Document doc = criarDocumento(employee, aso, DocumentStatus.VALID);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.PATCH, "/employees/" + employee.getId() + "/status",
                            Map.of("status", "ACTIVE")).andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                            Map.of("status", "REJECTED", "observation", "Revogado")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(200, res.status2());
            Assertions.assertTrue(res.status1() == 200 || res.status1() == 403);
            Assertions.assertEquals("REJECTED",
                    jdbcTemplate.queryForObject("select status from documents", String.class));
            Assertions.assertEquals("PENDING_DOCUMENTS",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));

            if (res.status1() == 200) {
                Assertions.assertEquals(2, contar("partner_employee_history"));
            } else {
                Assertions.assertEquals(1, contar("partner_employee_history"));
            }
        }
    }

    @Test
    void naoDeveHomologarEmCriacaoDeTipoObrigatorioERevisaoSimultaneas() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
            Document doc = criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.POST, "/document-types",
                            Map.of("name", "NR-35", "required", true)).andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/documents/" + doc.getId() + "/status",
                            Map.of("status", "VALID")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(200, res.status1());
            Assertions.assertEquals(200, res.status2());
            Assertions.assertEquals(2, contar("document_types"));
            Assertions.assertEquals("VALID",
                    jdbcTemplate.queryForObject("select status from documents", String.class));
            Assertions.assertEquals("PENDING_DOCUMENTS",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));

            int historicos = contar("partner_employee_history");
            Assertions.assertTrue(historicos == 0 || historicos == 2,
                    "Histórico esperado 0 ou 2 conforme a ordem, mas foi: " + historicos);
        }
    }

    @Test
    void naoDeveDeixarAtivoEmCriacaoDeTipoObrigatorioEAtivacaoSimultaneas() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.HOMOLOGATED);
            criarDocumento(employee, aso, DocumentStatus.VALID);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.POST, "/document-types",
                            Map.of("name", "NR-35", "required", true)).andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/employees/" + employee.getId() + "/status",
                            Map.of("status", "ACTIVE")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(200, res.status1());
            Assertions.assertTrue(res.status2() == 200 || res.status2() == 403);
            Assertions.assertEquals("PENDING_DOCUMENTS",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));

            if (res.status2() == 200) {
                Assertions.assertEquals(2, contar("partner_employee_history"));
            } else {
                Assertions.assertEquals(1, contar("partner_employee_history"));
            }
        }
    }

    @Test
    void naoDevePerderPromocaoEmExclusaoDeTipoObrigatorioERevisaoSimultaneas() throws Exception {
        for (int i = 0; i < REPETICOES; i++) {
            limparBanco();
            DocumentType aso = criarTipo("ASO", true);
            DocumentType nr35 = criarTipo("NR-35", true);
            PartnerEmployee employee = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
            Document docAso = criarDocumento(employee, aso, DocumentStatus.UNDER_REVIEW);

            ResultadoPar res = executarEmParalelo(
                    () -> enviar(HttpMethod.DELETE, "/document-types/" + nr35.getId(), "")
                            .andReturn().getResponse().getStatus(),
                    () -> enviar(HttpMethod.PATCH, "/documents/" + docAso.getId() + "/status",
                            Map.of("status", "VALID")).andReturn().getResponse().getStatus()
            );

            Assertions.assertEquals(204, res.status1());
            Assertions.assertEquals(200, res.status2());
            Assertions.assertEquals("HOMOLOGATED",
                    jdbcTemplate.queryForObject("select status from partner_employees", String.class));
            Assertions.assertEquals(1, contar("partner_employee_history"));
        }
    }
}
