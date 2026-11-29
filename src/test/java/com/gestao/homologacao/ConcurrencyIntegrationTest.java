package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
 * cobrindo tanto disputas sincronizadas por barreira quanto intercalações determinísticas
 * controladas por conexões auxiliares que seguram bloqueios no PostgreSQL.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class ConcurrencyIntegrationTest extends ApiIntegrationTest {

    private static final int REPETICOES = 8;

    @Autowired
    private DataSource dataSource;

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

    @Test
    void naoDeveHomologarFuncionarioCriadoEAprovadoDuranteCriacaoDeTipoObrigatorio() throws Exception {
        DocumentType aso = criarTipo("ASO", true);
        PartnerEmployee funcionarioExistente = criarFuncionario(
                "Existente", "11144477735", EmployeeStatus.PENDING_DOCUMENTS);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<Integer> criacaoTipo = null;
        Future<Integer> revisaoDocumento = null;
        try (Connection conexaoBloqueio = dataSource.getConnection()) {
            conexaoBloqueio.setAutoCommit(false);
            int pidConexao = obterPidDaConexao(conexaoBloqueio);
            bloquearLinha(conexaoBloqueio, "select id from partner_employees where id = ? for update",
                    funcionarioExistente.getId());

            try {
                criacaoTipo = executor.submit(() -> enviar(HttpMethod.POST, "/document-types",
                        Map.of("name", "NR-35", "required", true)).andReturn().getResponse().getStatus());
                int pidCriacaoTipo = aguardarPidBloqueadoPor(pidConexao, criacaoTipo);

                PartnerEmployee funcionarioNovo = criarFuncionario(
                        "Novo", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
                Document docNovo = criarDocumento(funcionarioNovo, aso, DocumentStatus.UNDER_REVIEW);

                revisaoDocumento = executor.submit(() -> enviar(HttpMethod.PATCH,
                        "/documents/" + docNovo.getId() + "/status",
                        Map.of("status", "VALID")).andReturn().getResponse().getStatus());

                boolean revisaoAguardouTipo = aguardarBloqueioOuConclusao(pidCriacaoTipo, 1, revisaoDocumento);

                conexaoBloqueio.rollback();

                Assertions.assertEquals(200, criacaoTipo.get(10, TimeUnit.SECONDS));
                Assertions.assertEquals(200, revisaoDocumento.get(10, TimeUnit.SECONDS));

                String statusNovo = jdbcTemplate.queryForObject(
                        "select status from partner_employees where id = ?",
                        String.class,
                        funcionarioNovo.getId()
                );
                Assertions.assertEquals("PENDING_DOCUMENTS", statusNovo);
                Assertions.assertTrue(revisaoAguardouTipo,
                        "A revisão deveria aguardar o bloqueio de tabela da criação de tipo obrigatório");
                Assertions.assertEquals(0, contar("partner_employee_history"));
            } finally {
                desfazerSilenciosamente(conexaoBloqueio);
            }
        } finally {
            encerrarExecutor(executor, criacaoTipo, revisaoDocumento);
        }
    }

    @Test
    void deveSerializarDuasMutacoesDeTipoSimultaneasPeloBloqueioDeTabela() throws Exception {
        DocumentType aso = criarTipo("ASO", true);
        DocumentType nr35 = criarTipo("NR-35", true);
        PartnerEmployee funcionario = criarFuncionario("Maria", "52998224725", EmployeeStatus.PENDING_DOCUMENTS);
        criarDocumento(funcionario, aso, DocumentStatus.VALID);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<Integer> criacaoNr10 = null;
        Future<Integer> exclusaoNr35 = null;
        try (Connection conexaoTabela = dataSource.getConnection();
             Connection conexaoFuncionario = dataSource.getConnection()) {
            conexaoTabela.setAutoCommit(false);
            conexaoFuncionario.setAutoCommit(false);

            int pidTabela = obterPidDaConexao(conexaoTabela);
            int pidFuncionario = obterPidDaConexao(conexaoFuncionario);

            // SHARE UPDATE EXCLUSIVE conflita com SHARE ROW EXCLUSIVE e SHARE, mas não com INSERT/DELETE comuns
            try (Statement st = conexaoTabela.createStatement()) {
                st.execute("lock table document_types in share update exclusive mode");
            }
            bloquearLinha(conexaoFuncionario, "select id from partner_employees where id = ? for update",
                    funcionario.getId());

            try {
                criacaoNr10 = executor.submit(() -> enviar(HttpMethod.POST, "/document-types",
                        Map.of("name", "NR-10", "required", true)).andReturn().getResponse().getStatus());
                boolean criacaoAguardouTabela = aguardarBloqueioOuConclusao(pidTabela, 1, criacaoNr10);

                exclusaoNr35 = executor.submit(() -> enviar(HttpMethod.DELETE,
                        "/document-types/" + nr35.getId(), "").andReturn().getResponse().getStatus());
                boolean ambasAguardaramTabela = aguardarBloqueioOuConclusao(
                        pidTabela, 2, criacaoNr10, exclusaoNr35);

                // Libera o bloqueio da tabela: apenas uma mutação deve avançar até o funcionário;
                // a outra deve permanecer retida no bloqueio SHARE ROW EXCLUSIVE de document_types
                conexaoTabela.rollback();

                boolean umaAvancouAteFuncionario = aguardarBloqueioOuConclusao(
                        pidFuncionario, 1, criacaoNr10, exclusaoNr35);
                Integer aguardandoTabela = jdbcTemplate.queryForObject(
                        "select count(*) from pg_locks where relation = 'document_types'::regclass and not granted",
                        Integer.class
                );

                conexaoFuncionario.rollback();

                int statusCriacao = criacaoNr10.get(10, TimeUnit.SECONDS);
                int statusExclusao = exclusaoNr35.get(10, TimeUnit.SECONDS);

                Assertions.assertTrue(criacaoAguardouTabela && ambasAguardaramTabela,
                        "Ambas as mutações de tipo deveriam aguardar o bloqueio de tabela em document_types");
                Assertions.assertTrue(umaAvancouAteFuncionario,
                        "Uma mutação deveria avançar até a reavaliação enquanto a outra aguarda na tabela");
                Assertions.assertEquals(1, aguardandoTabela,
                        "A segunda mutação deveria estar aguardando o bloqueio de tabela da primeira");
                Assertions.assertEquals(200, statusCriacao);
                Assertions.assertEquals(204, statusExclusao);
                Assertions.assertEquals(2, contar("document_types"));
                Assertions.assertEquals("PENDING_DOCUMENTS", jdbcTemplate.queryForObject(
                        "select status from partner_employees where id = ?", String.class, funcionario.getId()));
            } finally {
                desfazerSilenciosamente(conexaoTabela);
                desfazerSilenciosamente(conexaoFuncionario);
            }
        } finally {
            encerrarExecutor(executor, criacaoNr10, exclusaoNr35);
        }
    }

    @Test
    void deveProtegerDisputaPorDocumentoOrfao() throws Exception {
        // Caso 1: disputa direta pelo mesmo documento órfão (REJECTED x VALID)
        Long idOrfaoRevisao = jdbcTemplate.queryForObject(
                "insert into documents (file_name, file_path, status, employee_id, document_type_id) "
                        + "values ('orfao-revisao.pdf', 'inexistente.pdf', 'UNDER_REVIEW', null, null) returning id",
                Long.class
        );

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<Integer> primeiraOp = null;
        Future<Integer> segundaOp = null;
        try (Connection conexaoDoc = dataSource.getConnection()) {
            conexaoDoc.setAutoCommit(false);
            int pidDoc = obterPidDaConexao(conexaoDoc);
            bloquearLinha(conexaoDoc, "select id from documents where id = ? for update", idOrfaoRevisao);

            try {
                primeiraOp = executor.submit(() -> enviar(HttpMethod.PATCH,
                        "/documents/" + idOrfaoRevisao + "/status",
                        Map.of("status", "REJECTED", "observation", "Ilegível")).andReturn().getResponse().getStatus());
                boolean rejeicaoAguardou = aguardarBloqueioOuConclusao(pidDoc, 1, primeiraOp);

                segundaOp = executor.submit(() -> enviar(HttpMethod.PATCH,
                        "/documents/" + idOrfaoRevisao + "/status",
                        Map.of("status", "VALID")).andReturn().getResponse().getStatus());
                boolean ambasAguardaram = aguardarBloqueioOuConclusao(pidDoc, 2, primeiraOp, segundaOp);

                conexaoDoc.rollback();

                int statusRejeicao = primeiraOp.get(10, TimeUnit.SECONDS);
                int statusAprovacao = segundaOp.get(10, TimeUnit.SECONDS);

                Assertions.assertTrue(rejeicaoAguardou && ambasAguardaram,
                        "As duas revisões do documento órfão deveriam aguardar o bloqueio da linha do documento");
                Assertions.assertEquals(200, statusRejeicao);
                Assertions.assertTrue(statusAprovacao == 403 || statusAprovacao == 200);
                Assertions.assertEquals("REJECTED", jdbcTemplate.queryForObject(
                        "select status from documents where id = ?", String.class, idOrfaoRevisao));
            } finally {
                desfazerSilenciosamente(conexaoDoc);
            }
        } finally {
            encerrarExecutor(executor, primeiraOp, segundaOp);
        }

        // Caso 2: disputa pelo mesmo documento órfão entre revisão (REJECTED) e exclusão (DELETE)
        limparBanco();
        Path arquivoOrfao = Path.of("target/test-uploads/orfao-revisao-exclusao.pdf");
        Files.createDirectories(arquivoOrfao.getParent());
        Files.writeString(arquivoOrfao, "conteudo");
        Long idOrfaoExclusaoRevisao = jdbcTemplate.queryForObject(
                "insert into documents (file_name, file_path, status, employee_id, document_type_id) "
                        + "values ('orfao-del.pdf', 'orfao-revisao-exclusao.pdf', 'UNDER_REVIEW', null, null) returning id",
                Long.class
        );

        ExecutorService executorDelRev = Executors.newFixedThreadPool(2);
        Future<Integer> revisaoOrfao = null;
        Future<Integer> exclusaoOrfao = null;
        try {
            try (Connection conexaoDoc = dataSource.getConnection()) {
                conexaoDoc.setAutoCommit(false);
                int pidDoc = obterPidDaConexao(conexaoDoc);
                bloquearLinha(conexaoDoc, "select id from documents where id = ? for update", idOrfaoExclusaoRevisao);

                try {
                    revisaoOrfao = executorDelRev.submit(() -> enviar(HttpMethod.PATCH,
                            "/documents/" + idOrfaoExclusaoRevisao + "/status",
                            Map.of("status", "REJECTED", "observation", "Ilegível"))
                            .andReturn().getResponse().getStatus());
                    boolean revisaoAguardou = aguardarBloqueioOuConclusao(pidDoc, 1, revisaoOrfao);

                    exclusaoOrfao = executorDelRev.submit(() -> mockMvc.perform(
                            delete("/documents/" + idOrfaoExclusaoRevisao)).andReturn().getResponse().getStatus());
                    boolean ambasAguardaram = aguardarBloqueioOuConclusao(pidDoc, 2, revisaoOrfao, exclusaoOrfao);

                    conexaoDoc.rollback();

                    int statusRevisao = revisaoOrfao.get(10, TimeUnit.SECONDS);
                    int statusExclusao = exclusaoOrfao.get(10, TimeUnit.SECONDS);

                    Assertions.assertTrue(revisaoAguardou && ambasAguardaram,
                            "Revisão e exclusão do documento órfão deveriam aguardar o bloqueio da linha");
                    Assertions.assertEquals(200, statusRevisao);
                    Assertions.assertEquals(403, statusExclusao);
                    Assertions.assertEquals("REJECTED", jdbcTemplate.queryForObject(
                            "select status from documents where id = ?", String.class, idOrfaoExclusaoRevisao));
                    Assertions.assertTrue(Files.exists(arquivoOrfao));
                } finally {
                    desfazerSilenciosamente(conexaoDoc);
                }
            } finally {
                encerrarExecutor(executorDelRev, revisaoOrfao, exclusaoOrfao);
            }
        } finally {
            Files.deleteIfExists(arquivoOrfao);
        }

        // Caso 3: exclusão de documento órfão concorrente à exclusão do tipo vinculado (bloqueio de tabela)
        limparBanco();
        DocumentType tipo = criarTipo("Opcional", false);
        Long idOrfaoComTipo = jdbcTemplate.queryForObject(
                "insert into documents (file_name, file_path, status, employee_id, document_type_id) "
                        + "values ('orfao-tipo.pdf', 'inexistente.pdf', 'UNDER_REVIEW', null, ?) returning id",
                Long.class,
                tipo.getId()
        );

        ExecutorService executorTipo = Executors.newFixedThreadPool(2);
        Future<Integer> exclusaoDoc = null;
        Future<Integer> exclusaoTipo = null;
        try (Connection conexaoDoc = dataSource.getConnection()) {
            conexaoDoc.setAutoCommit(false);
            int pidDoc = obterPidDaConexao(conexaoDoc);
            bloquearLinha(conexaoDoc, "select id from documents where id = ? for update", idOrfaoComTipo);

            try {
                exclusaoDoc = executorTipo.submit(() -> mockMvc.perform(delete("/documents/" + idOrfaoComTipo))
                        .andReturn().getResponse().getStatus());
                int pidExclusaoDoc = aguardarPidBloqueadoPor(pidDoc, exclusaoDoc);

                exclusaoTipo = executorTipo.submit(() -> enviar(HttpMethod.DELETE,
                        "/document-types/" + tipo.getId(), "").andReturn().getResponse().getStatus());
                boolean exclusaoTipoAguardou = aguardarBloqueioOuConclusao(pidExclusaoDoc, 1, exclusaoTipo);

                conexaoDoc.rollback();

                int statusExclusaoDoc = exclusaoDoc.get(10, TimeUnit.SECONDS);
                int statusExclusaoTipo = exclusaoTipo.get(10, TimeUnit.SECONDS);

                Assertions.assertTrue(exclusaoTipoAguardou,
                        "A exclusão do tipo deveria aguardar o bloqueio de tabela da operação no documento órfão");
                Assertions.assertEquals(204, statusExclusaoDoc);
                Assertions.assertEquals(204, statusExclusaoTipo);
                Assertions.assertEquals(0, contar("documents"));
                Assertions.assertEquals(0, contar("document_types"));
            } finally {
                desfazerSilenciosamente(conexaoDoc);
            }
        } finally {
            encerrarExecutor(executorTipo, exclusaoDoc, exclusaoTipo);
        }
    }

    private int obterPidDaConexao(Connection conexao) throws SQLException {
        try (Statement st = conexao.createStatement();
             ResultSet rs = st.executeQuery("select pg_backend_pid()")) {
            Assertions.assertTrue(rs.next(), "Não foi possível obter o PID da conexão no PostgreSQL");
            return rs.getInt(1);
        }
    }

    private void bloquearLinha(Connection conexao, String sql, Long id) throws SQLException {
        try (PreparedStatement ps = conexao.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                Assertions.assertTrue(rs.next(), "Registro para bloqueio não encontrado: " + id);
            }
        }
    }

    private int aguardarPidBloqueadoPor(int pidBloqueador, Future<?> operacao) throws InterruptedException {
        long limiteNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < limiteNanos) {
            List<Integer> pids = jdbcTemplate.queryForList(
                    "select pid from pg_stat_activity "
                            + "where datname = current_database() and ? = any(pg_blocking_pids(pid))",
                    Integer.class,
                    pidBloqueador
            );
            if (!pids.isEmpty()) {
                return pids.get(0);
            }
            if (operacao.isDone()) {
                Assertions.fail("A operação concluiu sem aguardar o bloqueio retido pelo PID " + pidBloqueador);
            }
            Thread.sleep(10);
        }
        Assertions.fail("Tempo esgotado aguardando operação ficar bloqueada pelo PID " + pidBloqueador);
        return -1;
    }

    private boolean aguardarBloqueioOuConclusao(int pidBloqueador, int quantidadeEsperada, Future<?>... operacoes)
            throws InterruptedException {
        long limiteNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < limiteNanos) {
            // Conta a fila inteira: a segunda operação na mesma linha aguarda a primeira, não o bloqueador
            Integer bloqueadas = jdbcTemplate.queryForObject(
                    "with recursive fila(pid) as (select cast(? as integer) union "
                            + "select a.pid from pg_stat_activity a join fila f on f.pid = any(pg_blocking_pids(a.pid)) "
                            + "where a.datname = current_database()) "
                            + "select count(*) - 1 from fila",
                    Integer.class,
                    pidBloqueador
            );
            if (bloqueadas != null && bloqueadas >= quantidadeEsperada) {
                return true;
            }
            for (Future<?> operacao : operacoes) {
                if (operacao.isDone()) {
                    return false;
                }
            }
            Thread.sleep(10);
        }
        return false;
    }

    private void desfazerSilenciosamente(Connection conexao) {
        try {
            conexao.rollback();
        } catch (SQLException ignored) {
        }
    }

    private void encerrarExecutor(ExecutorService executor, Future<?>... operacoes) throws InterruptedException {
        for (Future<?> operacao : operacoes) {
            if (operacao != null) {
                try {
                    operacao.get(5, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            }
        }
        executor.shutdownNow();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}
