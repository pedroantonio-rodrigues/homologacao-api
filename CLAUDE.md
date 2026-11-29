# CLAUDE.md

API REST (`com.gestao.homologacao`) para homologar funcionários de empresas terceirizadas.
**Objetivo de negócio:** impedir que um trabalhador execute serviços sem a documentação obrigatória em dia (NR-10, NR-35, ASO). Avalie toda mudança por essa ótica: em caso de dúvida, o sistema não deve liberar.

Retrato feito na Fase 0 e atualizado nas Fases 1, 2 e 3B (2026-11-29). Descreve o código como ele **é**. Projeto didático (sem empresa ou pessoas reais), desenvolvido com as melhores práticas de mercado.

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
| `dto` | `ApiError`, `DocumentDownload` (record), `DocumentResponseDTO`, `DocumentReviewRequestDTO`, `DocumentTypeRequestDTO`, `DocumentTypeResponseDTO`, `EmployeeApprovalRequestDTO`, `PageResponseDTO` (record), `PartnerRequestDTO`, `PartnerResponseDTO`, `PartnerEmployeeRequestDTO`, `PartnerEmployeeResponseDTO`, `PartnerEmployeeHistoryResponseDTO` |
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
4. `PATCH /documents/{id}/status` (corpo `status`, só `VALID` ou `REJECTED`, e `observation`, obrigatória na rejeição; `DocumentService.updateStatus`) permite apenas `UNDER_REVIEW` → `VALID` ou `REJECTED` e `VALID` → `REJECTED` (`REJECTED` e `EXPIRED` são finais; repetir o status atual ou voltar a `UNDER_REVIEW` lança `BlockedActionException` sem alterar o documento nem gravar histórico), grava `DocumentHistory` e chama `PartnerEmployeeService.checkHomologation`.
5. `checkHomologation` ignora quem está `HOMOLOGATED` ou `ACTIVE`; se houver ao menos um tipo obrigatório e um documento `VALID` para cada um, passa a `HOMOLOGATED` e grava histórico. Só promove, nunca rebaixa.
6. `PATCH /employees/{id}/status` (`PartnerEmployeeService.updateStatus`) aceita qualquer transição, com uma única trava: `ACTIVE` exige estado atual `HOMOLOGATED`.

Demais rotas: `GET /partners` e `GET /employees?status=` (paginadas: `page`, `size` até 100, `sort` por campos permitidos; resposta `PageResponseDTO`); `GET /employees/{id}`, `/employees/pending-review`; `GET /document-types`, `/{id}`, `/required`; `DELETE /document-types/{id}`; `GET /documents/employee/{employeeId}`, `/documents/download/{id}`; `DELETE /documents/{id}`.

## Convenções observadas

- Camadas: controller, service, repository.
- DTOs com sufixo `RequestDTO`/`ResponseDTO`, classes Lombok `@Getter @Setter`; conversão manual por métodos `convertToResponseDTO`, com o mapeamento de documento centralizado em `DocumentResponseDTO.from` (usado por `DocumentService` e `PartnerEmployeeService`, expondo também `observation`).
- Entidades: `@Getter @Setter`, id `IDENTITY`, enums como `STRING`.
- Injeção de dependência por construtor.
- Transações: `jakarta.transaction.Transactional` nos métodos de escrita de `PartnerEmployeeService`; `PartnerService`, `DocumentTypeService`, `DocumentService` e as leituras de `PartnerEmployeeService` usam a anotação do Spring (`readOnly = true` nas leituras). Em `DocumentService.deleteDocument`, a remoção do arquivo físico ocorre somente após o commit (`TransactionSynchronizationManager.registerSynchronization`).
- Paginação: sem fetch join de coleção; coleções carregadas em lote (`default_batch_fetch_size`).
- Erros: tudo em `ApiError` pelo `GlobalExceptionHandler` (estende `ResponseEntityExceptionHandler`). `BlockedActionException` (403) para regra de negócio; `ResourceNotFoundException` e `FileNotFoundException` (404); `ConflictException` e `DataIntegrityViolationException` (409, mensagem genérica no segundo caso); validação, corpo ou parâmetro inválido e `InvalidRequestException` (400); demais `RuntimeException` (500 sem detalhes internos, exceto `FileStorageException`).
- Validação: `@Valid` nos corpos de parceiro, tipo de documento, funcionário, status de funcionário e revisão de documento. Enum no JSON somente pelo nome.
- Nomes: classes, métodos e campos em inglês; comentários, mensagens de erro, descrições Swagger e nomes de testes (`deve...`, `naoDeve...`) em português. Commits antigos em inglês; os novos devem ser em português.

## Regras de negócio (README) e situação real

| Regra | Situação no código |
|---|---|
| Só ativar quem está `HOMOLOGATED` | Imposta no PATCH, mas **contornável**: o mesmo PATCH aceita `HOMOLOGATED` manual sem documento algum |
| Homologar quando houver `VALID` para cada tipo obrigatório | Cumprida na revisão; ignora `expirationDate`; não reavalia quando documento é rejeitado/excluído ou tipos mudam; revisões simultâneas podem não homologar; pode reativar `INACTIVE` como `HOMOLOGATED` |
| Não excluir documentos de funcionário homologado | Bloqueia se o funcionário estiver `HOMOLOGATED`, se o documento não estiver `UNDER_REVIEW` ou se já houver histórico em `DocumentHistory` (`ACTIVE` e `INACTIVE` ainda podem excluir documentos em `UNDER_REVIEW` sem histórico); arquivo físico removido apenas após commit |
| Toda mudança de status gera histórico | Cumprida nas mudanças por PATCH (com transições de documento restritas a `UNDER_REVIEW` → `VALID`/`REJECTED` e `VALID` → `REJECTED`) e na homologação automática; criação/upload não gera registro inicial e a exclusão pela API é bloqueada quando já há histórico |
| Arquivo com nome UUID, nome original no download, proteção contra path traversal | Cumprida em linhas gerais; nome original com caracteres fora de Latin-1 faz o header `Content-Disposition` ser descartado |

Não trate as lacunas acima como comportamento desejado. Há **regras aprovadas** para a correção na issue #4 (Fase 3: homologação só automática; rejeição ou exclusão de documento obrigatório devolve a `PENDING_DOCUMENTS`; reativação de `INACTIVE`; exclusão só antes da revisão; `POST` com `id` existente; concorrência; `required` nulo) e na issue #6 (Fase 5: expiração e preenchimento de `expirationDate`). Siga o texto das issues; o que elas não cobrem depende de decisão de negócio.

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
