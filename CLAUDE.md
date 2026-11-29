# CLAUDE.md

API REST (`com.gestao.homologacao`) para homologar funcionários de empresas terceirizadas.
**Objetivo de negócio:** impedir que um trabalhador execute serviços sem a documentação obrigatória em dia (NR-10, NR-35, ASO). Avalie toda mudança por essa ótica: em caso de dúvida, o sistema não deve liberar.

Retrato feito na Fase 0 e atualizado na Fase 1 (2026-11-29). Descreve o código como ele **é**. Projeto didático (sem empresa ou pessoas reais), desenvolvido com as melhores práticas de mercado.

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
| `controllers` | `PartnerController`, `PartnerEmployeeController`, `DocumentTypeController`, `DocumentController` |
| `services` | `PartnerEmployeeService`, `DocumentService`, `FileStorageService` |
| `repositories` | `JpaRepository` de cada entidade, exceto `PartnerEmployeeHistory` (salvo por cascade) |
| `entities` | `Partner`, `PartnerEmployee`, `PartnerEmployeeHistory`, `Document`, `DocumentHistory`, `DocumentType` |
| `enums` | `PartnerStatus`, `EmployeeStatus`, `DocumentStatus` |
| `dto` | `ApiError`, `DocumentDownload` (record), `DocumentResponseDTO`, `EmployeeApprovalRequestDTO`, `PartnerEmployeeRequestDTO`, `PartnerEmployeeResponseDTO`, `PartnerEmployeeHistoryResponseDTO` |
| `exceptions` | `GlobalExceptionHandler`, `ResourceNotFoundException`, `BlockedActionException`, `FileNotFoundException`, `FileStorageException` |

### Relações

- `Partner` 1:N `PartnerEmployee` (cascade ALL)
- `PartnerEmployee` 1:N `Document` e 1:N `PartnerEmployeeHistory` (cascade ALL)
- `Document` N:1 `DocumentType`; `Document` 1:N `DocumentHistory` (cascade ALL: apagar o documento apaga o histórico dele)
- Nenhuma coluna tem `nullable=false`; a única restrição de unicidade é `PartnerEmployee.cpf`.

### Status

- Funcionário: `PENDING_DOCUMENTS` (padrão), `HOMOLOGATED`, `ACTIVE`, `INACTIVE`
- Documento: `UNDER_REVIEW` (no upload), `VALID`, `REJECTED`, `EXPIRED`
- Parceiro: `PENDING`, `APPROVED`, `REJECTED` (nunca consultado por regra alguma)

### Fluxo

1. `POST /partners`, `POST /document-types` (entidades JPA direto como corpo).
2. `POST /employees/{partnerId}` cria em `PENDING_DOCUMENTS`.
3. `POST /documents/upload` grava o arquivo (nome UUID) e cria o documento em `UNDER_REVIEW`.
4. `PATCH /documents/{id}/status` (`DocumentService.updateStatus`) muda o status, grava `DocumentHistory` e chama `PartnerEmployeeService.checkHomologation`.
5. `checkHomologation` ignora quem está `HOMOLOGATED` ou `ACTIVE`; se houver ao menos um tipo obrigatório e um documento `VALID` para cada um, passa a `HOMOLOGATED` e grava histórico. Só promove, nunca rebaixa.
6. `PATCH /employees/{id}/status` (`PartnerEmployeeService.updateStatus`) aceita qualquer transição, com uma única trava: `ACTIVE` exige estado atual `HOMOLOGATED`.

Demais rotas: `GET /partners`; `GET /employees?status=`, `/employees/{id}`, `/employees/pending-review`; `GET /document-types`, `/{id}`, `/required`; `DELETE /document-types/{id}`; `GET /documents/employee/{employeeId}`, `/documents/download/{id}`; `DELETE /documents/{id}`.

## Convenções observadas

- Camadas: controller, service, repository. **Exceções:** `PartnerController` e `DocumentTypeController` usam o repository direto (não há service); `PartnerEmployeeController` consulta repositories em `list` e `findById`.
- DTOs com sufixo `RequestDTO`/`ResponseDTO`, classes Lombok `@Getter @Setter`; conversão manual por métodos `convertToResponseDTO` (o mapeamento de documento está duplicado nos dois services). **Exceção:** parceiros e tipos de documento expõem entidades.
- Entidades: `@Getter @Setter`, id `IDENTITY`, enums como `STRING`.
- Injeção de dependência misturada: construtor em `DocumentService`, `DocumentController` e `FileStorageService`; `@Autowired` em campo em `PartnerEmployeeService`, `PartnerController`, `PartnerEmployeeController` e `DocumentTypeController`. Em código novo, preferir construtor.
- Transações: `jakarta.transaction.Transactional` nos métodos de escrita dos services; leituras dependem de `open-in-view` (ligado por padrão).
- Erros: regra de negócio violada lança `BlockedActionException` (403); inexistente, `ResourceNotFoundException` (404). O `GlobalExceptionHandler` responde `ApiError` para validação, essas duas e `RuntimeException`. Esse último transforma em **500** (com a mensagem interna) inclusive `FileNotFoundException`, JSON inválido, enum inválido, CPF duplicado e upload grande demais. Erros do Spring que não são `RuntimeException` (rota inexistente, parâmetro ausente) saem no formato padrão do Boot.
- Validação: `@Valid` apenas nos dois corpos de `/employees`.
- Nomes: classes, métodos e campos em inglês; comentários, mensagens de erro, descrições Swagger e nomes de testes (`deve...`, `naoDeve...`) em português. Commits antigos em inglês; os novos devem ser em português.

## Regras de negócio (README) e situação real

| Regra | Situação no código |
|---|---|
| Só ativar quem está `HOMOLOGATED` | Imposta no PATCH, mas **contornável**: o mesmo PATCH aceita `HOMOLOGATED` manual sem documento algum |
| Homologar quando houver `VALID` para cada tipo obrigatório | Cumprida na revisão; ignora `expirationDate`; não reavalia quando documento é rejeitado/excluído ou tipos mudam; revisões simultâneas podem não homologar; pode reativar `INACTIVE` como `HOMOLOGATED` |
| Não excluir documentos de funcionário homologado | **Parcial**: só bloqueia `HOMOLOGATED`; `ACTIVE` e `INACTIVE` podem excluir |
| Toda mudança de status gera histórico | Cumprida nas mudanças por PATCH e na homologação automática; criação/upload não gera registro inicial e excluir documento apaga o histórico |
| Arquivo com nome UUID, nome original no download, proteção contra path traversal | Cumprida em linhas gerais; nome original com caracteres fora de Latin-1 faz o header `Content-Disposition` ser descartado |

Não trate as lacunas acima como comportamento desejado. Há **regras aprovadas** para a correção na issue #4 (Fase 3: homologação só automática; rejeição ou exclusão de documento obrigatório devolve a `PENDING_DOCUMENTS`; reativação de `INACTIVE`; exclusão só antes da revisão; `POST` com `id` existente; concorrência; `required` nulo) e na issue #6 (Fase 5: expiração e preenchimento de `expirationDate`). Siga o texto das issues; o que elas não cobrem depende de decisão de negócio.

## Riscos conhecidos (ainda não corrigidos)

| Risco | Onde |
|---|---|
| `POST` com `id` existente sobrescreve parceiro ou tipo de documento | `PartnerController.create`, `DocumentTypeController.create` (entidade como corpo + `save`) |
| `required` nulo causa `NullPointerException` (500) em `/document-types/required` e na verificação de homologação | `DocumentTypeController.getRequiredTypes`, `PartnerEmployeeService.checkHomologation` |
| Nenhum caminho preenche `expirationDate` | `DocumentService.uploadDocument` e `updateStatus` |
| XSS armazenado: upload sem validação de tipo e download `inline` com o tipo detectado do arquivo | `DocumentController.downloadFile`, `FileStorageService` |
| CORS (`http://localhost:5173`) só em dois controllers; parceiros e tipos de documento ficam sem | `PartnerEmployeeController` e `DocumentController` têm `@CrossOrigin` |
| `position` do funcionário nunca é preenchido | `PartnerEmployeeRequestDTO`, `PartnerEmployeeService.createEmployee` |

## Regras de trabalho

- **Toda mudança de status (documento ou funcionário) gera histórico.** Vale para qualquer caminho novo ou alterado.
- **Toda mudança de schema é uma nova migração Flyway** em `src/main/resources/db/migration` (`V2__descricao.sql` em diante). Nunca editar migração já aplicada, inclusive a `V1__baseline.sql`. O Hibernate usa `ddl-auto=validate`.
- **Fluxo de trabalho:** seguir o padrão do time em [CONTRIBUTING.md](CONTRIBUTING.md) (GitHub Project, branches `DEV-N` a partir de `develop`, commits completos com mensagem curta em português e sem assinatura, pull request; merge em `develop` somente com revisor aprovando e CI verde, e as exceções que exigem o dono do projeto estão no padrão).
- Preservar alterações não commitadas do usuário; adicionar arquivos ao commit pelo nome.
- **Não inventar nomes de classes ou métodos:** conferir no código antes de citar ou chamar.
- **Ambiguidade de negócio deve ser perguntada**, não presumida.
- Não registrar senhas ou segredos em documentação, código novo ou commits. O repositório remoto é público (intencional).
- Arquivos em `uploads/` são dados enviados à aplicação (pasta ignorada pelo `.gitignore`; dois PDFs antigos seguem versionados): não commitar.
