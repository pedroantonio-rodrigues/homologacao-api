# CLAUDE.md

API REST (`com.gestao.homologacao`) para homologar funcionários de empresas terceirizadas.
**Objetivo de negócio:** impedir que um trabalhador execute serviços sem a documentação obrigatória em dia (NR-10, NR-35, ASO). Avalie toda mudança por essa ótica: em caso de dúvida, o sistema não deve liberar.

Retrato feito na Fase 0 e atualizado nas Fases 1, 2, 3B e 3C (2026-11-29). Descreve o código como ele **é**. Projeto didático (sem empresa ou pessoas reais), desenvolvido com as melhores práticas de mercado.

## Stack

Java 21, Spring Boot 3.3.0 (Web, Data JPA, Validation, Security), PostgreSQL 18, Flyway 11.20.3, Testcontainers 1.21.4, springdoc 2.6.0, Lombok, Maven Wrapper (Maven 3.9.12). As versões de Flyway e Testcontainers sobrescrevem as do Spring Boot (propriedades no `pom.xml`).

## Comandos

| Ação | Git Bash | PowerShell |
|---|---|---|
| Build e testes (igual ao CI) | `./mvnw -B -ntp clean verify` | `.\mvnw.cmd -B -ntp clean verify` |
| Testes | `./mvnw test` | `.\mvnw.cmd test` |
| Um teste | `./mvnw test -Dtest=PartnerEmployeeServiceTest` | `.\mvnw.cmd test "-Dtest=PartnerEmployeeServiceTest"` |
| Executar | `./mvnw spring-boot:run` | `.\mvnw.cmd spring-boot:run` |

- `JAVA_HOME` precisa apontar para um JDK 21. Se o padrão da máquina for outro, definir apenas no terminal, sem alterar a configuração global.
- Executar exige PostgreSQL 18 e `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`: variáveis de ambiente ou `.env` na raiz (modelo em `.env.example`; carregado por `spring.config.import`). API em `:8080`, Swagger em `/swagger`.
- Banco criado antes do Flyway exige um passo único (README, "Banco criado antes do Flyway"). No restante do tempo, `FLYWAY_BASELINE_ON_MIGRATE` fica desligado.
- Testes exigem o Docker em execução. Todo `@SpringBootTest` deve ter `@Import(TestcontainersConfiguration.class)`; `src/test/resources/config/application.properties` aponta para um host inválido, para que um teste sem o container falhe; variáveis `SPRING_DATASOURCE_*` no ambiente sobrepõem essa proteção (pendência).
- CI: `.github/workflows/ci.yml`, job `build-and-test` (não adicionar `name:` ao job: o id é o check a exigir na proteção de branch).

## Arquitetura

Pacotes em `src/main/java/com/gestao/homologacao`:

| Pacote | Conteúdo |
|---|---|
| `config` | `SecurityConfig` (`permitAll`, CSRF desligado) |
| `controllers` | `PartnerController`, `PartnerEmployeeController` (rotas `/employees` e `/partners/{partnerId}/employees`), `DocumentTypeController`, `DocumentController` |
| `services` | `PartnerService`, `PartnerEmployeeService`, `DocumentService`, `DocumentTypeService`, `FileStorageService`, `PageRequests` (valida paginação e ordenação) |
| `repositories` | `JpaRepository` de cada entidade, exceto `PartnerEmployeeHistory` (salvo por cascade) |
| `entities` | `Partner`, `PartnerEmployee`, `PartnerEmployeeHistory`, `Document`, `DocumentHistory`, `DocumentType` |
| `enums` | `PartnerStatus`, `EmployeeStatus`, `DocumentStatus` |
| `dto` | `ApiError`, `DocumentDownload` (record), `DocumentResponseDTO`, `DocumentReviewRequestDTO`, `DocumentTypeRequestDTO`, `DocumentTypeResponseDTO`, `EmployeeApprovalRequestDTO`, `EmployeeReactivationRequestDTO`, `PageResponseDTO` (record), `PartnerRequestDTO`, `PartnerResponseDTO`, `PartnerEmployeeRequestDTO`, `PartnerEmployeeResponseDTO`, `PartnerEmployeeHistoryResponseDTO` |
| `exceptions` | `GlobalExceptionHandler`, `ResourceNotFoundException`, `BlockedActionException`, `ConflictException`, `InvalidRequestException`, `FileNotFoundException`, `FileStorageException` |
| `validation` | `@Cpf`, `@Cnpj` (numérico e alfanumérico), `@ValidDocumentReview` e seus validadores |

### Relações

- `Partner` 1:N `PartnerEmployee` (cascade ALL)
- `PartnerEmployee` 1:N `Document` e 1:N `PartnerEmployeeHistory` (cascade ALL)
- `Document` N:1 `DocumentType`; `Document` 1:N `DocumentHistory` (cascade ALL no JPA; a exclusão pela API é bloqueada se o documento não estiver `UNDER_REVIEW` ou se já possuir registro em `DocumentHistory`)
- Colunas com `NOT NULL`: `document_types.required` (`V3__document_types_required_not_null.sql`). Demais colunas sem `nullable=false`. Unicidade: `PartnerEmployee.cpf` (texto gravado) e o CNPJ do parceiro sem pontuação (índice `uk_partners_cnpj`, `V2__cnpj_unico.sql`).

### Status

- Funcionário: `PENDING_DOCUMENTS` (padrão), `HOMOLOGATED`, `ACTIVE`, `INACTIVE`
- Documento: `UNDER_REVIEW` (no upload), `VALID`, `REJECTED`, `EXPIRED`
- Parceiro: `PENDING`, `APPROVED`, `REJECTED` (nunca consultado por regra alguma)

### Fluxo

1. `POST /partners` (`companyName`, `cnpj`; nasce `PENDING`) e `POST /document-types` (`name`, `required`).
2. `POST /partners/{partnerId}/employees` (`name`, `cpf`, `position`) cria em `PENDING_DOCUMENTS`.
3. `POST /documents/upload` grava o arquivo (nome UUID) e cria o documento em `UNDER_REVIEW`. Um novo upload do mesmo tipo cria outro documento e preserva eventual documento rejeitado.
4. `PATCH /documents/{id}/status` (corpo `status`, só `VALID` ou `REJECTED`, e `observation`, obrigatória na rejeição; `DocumentService.updateStatus`): pela API, `UNDER_REVIEW` e `EXPIRED` no corpo recebem 400 pelo validador (`@ValidDocumentReview`); no serviço, permite apenas `UNDER_REVIEW` → `VALID` ou `REJECTED` e `VALID` → `REJECTED` (`REJECTED` e `EXPIRED` são finais; repetir o status atual ou tentar transição inválida lança `BlockedActionException` — 403 — sem alterar o documento nem gravar histórico), grava `DocumentHistory` e reavalia o funcionário na mesma transação.
5. Reavaliação automática (`PartnerEmployeeService.checkHomologation` e `reevaluateAllEmployees`): funcionário é elegível somente quando existe ao menos um tipo obrigatório **e** um documento `VALID` para cada um (consultado via `DocumentRepository`; sem tipo obrigatório, ninguém é elegível; `documentType` ou `employee` nulo em dado antigo é ignorado com segurança). `PENDING_DOCUMENTS` elegível vira `HOMOLOGATED`; `HOMOLOGATED` ou `ACTIVE` não elegível volta a `PENDING_DOCUMENTS`; `INACTIVE` nunca muda sozinho; sem mudança de status não grava histórico. Executada na mesma transação (`Isolation.READ_COMMITTED`) após revisão ou exclusão de documento e criação ou exclusão de tipo de documento, com bloqueio de tabela em `document_types` (`SHARE` nas operações de funcionário/documento e `SHARE ROW EXCLUSIVE` nas mutações de tipos), seguido de bloqueio pessimista (`PESSIMISTIC_WRITE`) do funcionário (em ordem crescente de `id` nos lotes) e, nas revisões e exclusões de documento, de bloqueio pessimista (`PESSIMISTIC_WRITE`) da linha do documento.
6. `PATCH /employees/{id}/status` (`PartnerEmployeeService.updateStatus`) aceita apenas `ACTIVE` (partindo de `HOMOLOGATED`, revalidando a elegibilidade; se falhar, 403 sem alterar nada) e `INACTIVE` (de qualquer outro status), recusando `HOMOLOGATED`, `PENDING_DOCUMENTS` e o status atual com 403. `POST /employees/{id}/reactivation` (`PartnerEmployeeService.reactivate`, corpo opcional com `observation` até 255 caracteres) aceita apenas quem está `INACTIVE` e transiciona para `HOMOLOGATED` ou `PENDING_DOCUMENTS` conforme a elegibilidade, gravando histórico. Quando `observation` não é informada ou está em branco no `PATCH` ou na reativação, é gravado um motivo padrão no funcionário e no histórico. Todas as mudanças de status passam por um único método em `PartnerEmployeeService`.

Demais rotas: `GET /partners` e `GET /employees?status=` (paginadas: `page`, `size` até 100, `sort` por campos permitidos; resposta `PageResponseDTO`); `GET /employees/{id}`, `/employees/pending-review`; `POST /employees/{id}/reactivation`; `GET /document-types`, `/{id}`, `/required`; `DELETE /document-types/{id}`; `GET /documents/employee/{employeeId}`, `/documents/download/{id}`; `DELETE /documents/{id}`.

## Convenções observadas

- Camadas: controller, service, repository.
- DTOs com sufixo `RequestDTO`/`ResponseDTO`, classes Lombok `@Getter @Setter`; conversão manual por métodos `convertToResponseDTO`, com o mapeamento de documento centralizado em `DocumentResponseDTO.from` (usado por `DocumentService` e `PartnerEmployeeService`, expondo também `observation`).
- Entidades: `@Getter @Setter`, id `IDENTITY`, enums como `STRING`.
- Injeção de dependência por construtor.
- Transações: `org.springframework.transaction.annotation.Transactional` nos services (`readOnly = true` nas leituras; `isolation = Isolation.READ_COMMITTED` explícito nas transações que dependem dos bloqueios). Em `DocumentService.deleteDocument`, a remoção do arquivo físico ocorre somente após o commit (`TransactionSynchronizationManager.registerSynchronization`; exige sincronização ativa e registra falha em log sem desfazer o commit).
- Paginação: sem fetch join de coleção; coleções carregadas em lote (`default_batch_fetch_size`).
- Erros: tudo em `ApiError` pelo `GlobalExceptionHandler` (estende `ResponseEntityExceptionHandler`). `BlockedActionException` (403) para regra de negócio; `ResourceNotFoundException` e `FileNotFoundException` (404); `ConflictException` e `DataIntegrityViolationException` (409, mensagem genérica no segundo caso); validação, corpo ou parâmetro inválido e `InvalidRequestException` (400); demais `RuntimeException` (500 sem detalhes internos, exceto `FileStorageException`).
- Validação: `@Valid` nos corpos de parceiro, tipo de documento, funcionário, status/reativação de funcionário e revisão de documento. Enum no JSON somente pelo nome.
- Nomes: classes, métodos e campos em inglês; comentários, mensagens de erro, descrições Swagger e nomes de testes (`deve...`, `naoDeve...`) em português. Commits antigos em inglês; os novos devem ser em português.

## Regras de negócio (README) e situação real

| Regra | Situação no código |
|---|---|
| Só ativar quem está `HOMOLOGATED` | Cumprida: homologação é exclusivamente automática, e o `PATCH /employees/{id}/status` aceita apenas `ACTIVE` (de `HOMOLOGATED`, revalidando a elegibilidade) e `INACTIVE` (de qualquer outro status); saída de `INACTIVE` ocorre por `POST /employees/{id}/reactivation` |
| Homologar quando houver `VALID` para cada tipo obrigatório | Cumprida e protegida contra concorrência (exige ao menos um tipo obrigatório; reavalia na mesma transação após revisão/exclusão de documento e criação/exclusão de tipo; rebaixa `HOMOLOGATED`/`ACTIVE` não elegível para `PENDING_DOCUMENTS`; `INACTIVE` nunca muda sozinho); ainda ignora `expirationDate` (Fase 5) |
| Não excluir documentos de funcionário homologado | Bloqueia se o funcionário estiver `HOMOLOGATED`, se o documento não estiver `UNDER_REVIEW` ou se já houver histórico em `DocumentHistory` (`ACTIVE` e `INACTIVE` ainda podem excluir documentos em `UNDER_REVIEW` sem histórico, disparando reavaliação na mesma transação); arquivo físico removido apenas após commit |
| Toda mudança de status gera histórico | Cumprida nas mudanças manuais (`PATCH` de documento/funcionário e `POST` de reativação) e nas transições automáticas de homologação/rebaixamento, centralizadas em um único método de `PartnerEmployeeService`; sem mudança de status não há histórico; criação/upload não gera registro inicial e a exclusão pela API é bloqueada quando já há histórico |
| Arquivo com nome UUID, nome original no download, proteção contra path traversal | Cumprida em linhas gerais; nome original com caracteres fora de Latin-1 faz o header `Content-Disposition` ser descartado |

Não trate as lacunas restantes acima como comportamento desejado. Há **regras aprovadas** para as próximas entregas na issue #4 (Fase 3D: aprovação de parceiros; Fase 3E: migração de dados antigos) e na issue #6 (Fase 5: expiração e preenchimento de `expirationDate`). Siga o texto das issues; o que elas não cobrem depende de decisão de negócio.

## Riscos conhecidos (ainda não corrigidos)

| Risco | Onde |
|---|---|
| CPF antigo com pontuação não colide com o mesmo CPF sem pontuação | índice de `PartnerEmployee.cpf` |
| Nenhum caminho preenche `expirationDate` | `DocumentService.uploadDocument` e `updateStatus` |
| XSS armazenado: upload sem validação de tipo e download `inline` com o tipo detectado do arquivo | `DocumentController.downloadFile`, `FileStorageService` |
| CORS (`http://localhost:5173`) só em dois controllers; `/partners` (`PartnerController`) e tipos de documento ficam sem | `PartnerEmployeeController` e `DocumentController` têm `@CrossOrigin` |

## Regras de trabalho

- **Toda mudança de status (documento ou funcionário) gera histórico.** Vale para qualquer caminho novo ou alterado.
- **Toda mudança de schema é uma nova migração Flyway** em `src/main/resources/db/migration` (`V2__descricao.sql` em diante). Nunca editar migração já aplicada, inclusive a `V1__baseline.sql`. O Hibernate usa `ddl-auto=validate`.
- **Fluxo de trabalho:** seguir o padrão do time em [CONTRIBUTING.md](CONTRIBUTING.md) (GitHub Project, branches `DEV-N` a partir de `develop`, commits completos com mensagem curta em português e sem assinatura, pull request; merge em `develop` somente com revisor aprovando e CI verde; mudanças de regra de trabalho, merge, revisão, CI ou proteção de branch exigem o "ok" do dono do projeto, assim como as demais exceções do padrão).
- Preservar alterações não commitadas do usuário; adicionar arquivos ao commit pelo nome.
- **Não inventar nomes de classes ou métodos:** conferir no código antes de citar ou chamar.
- **Ambiguidade de negócio deve ser perguntada**, não presumida.
- Não registrar senhas ou segredos em documentação, código novo ou commits. O repositório remoto é público (intencional).
- Arquivos em `uploads/` são dados enviados à aplicação (pasta ignorada pelo `.gitignore`; dois PDFs antigos seguem versionados): não commitar.
