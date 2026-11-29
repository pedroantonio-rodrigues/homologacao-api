# CLAUDE.md

API REST (`com.gestao.homologacao`) para homologar funcionários de empresas terceirizadas.
**Objetivo de negócio:** impedir que um trabalhador execute serviços sem a documentação obrigatória em dia (NR-10, NR-35, ASO). Avalie toda mudança por essa ótica: em caso de dúvida, o sistema não deve liberar.

Retrato feito na Fase 0 (2026-11-29). Descreve o código como ele **é**. Projeto didático (sem empresa ou pessoas reais), desenvolvido com as melhores práticas de mercado.

## Stack

Java 17, Spring Boot 3.3.0 (Web, Data JPA, Validation, Security), PostgreSQL, H2 (testes), Flyway 10.10.0 (dependência presente, sem nenhuma migração), springdoc 2.6.0, Lombok, Maven Wrapper (Maven 3.9.12).

## Comandos

| Ação | Git Bash | PowerShell |
|---|---|---|
| Build | `./mvnw clean package` | `.\mvnw.cmd clean package` |
| Testes | `./mvnw test` | `.\mvnw.cmd test` |
| Um teste | `./mvnw test -Dtest=PartnerEmployeeServiceTest` | `.\mvnw.cmd test "-Dtest=PartnerEmployeeServiceTest"` |
| Executar | `./mvnw spring-boot:run` | `.\mvnw.cmd spring-boot:run` |

- Executar exige PostgreSQL em `localhost:5432`, banco `homologacao_db` (credenciais em `src/main/resources/application.properties`). API em `:8080`, Swagger em `/swagger`.
- Estado dos testes na Fase 0: 3 executados, 2 passam, `HomologacaoApplicationTests.contextLoads` falha sem PostgreSQL (não usa `@ActiveProfiles("test")`). Por isso `package` também falha nessa condição.
- Atenção: com o PostgreSQL ligado, esse teste conecta no banco de desenvolvimento e roda Flyway e `ddl-auto=update` nele.
- A configuração de teste válida é `src/test/resources/application-test.properties` (H2, `create-drop`, Flyway desligado). O arquivo homônimo em `src/main/resources` é só um comentário residual.
- `mvnw` está no git sem bit de execução (modo 100644).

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
- Injeção de dependência misturada: construtor em `DocumentService` e `DocumentController`; `@Autowired` em campo no restante. Em código novo, preferir construtor.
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

Não trate as lacunas acima como comportamento desejado. A correção de cada uma depende de decisão de negócio.

## Regras de trabalho

- **Toda mudança de status (documento ou funcionário) gera histórico.** Vale para qualquer caminho novo ou alterado.
- **A partir da Fase 1, toda mudança de schema é migração Flyway** em `src/main/resources/db/migration`. Hoje o schema vem de `ddl-auto=update` e a pasta está vazia.
- **Fluxo de trabalho:** seguir o padrão do time em [CONTRIBUTING.md](CONTRIBUTING.md) (GitHub Project, branches `DEV-N` a partir de `develop`, commits completos com mensagem curta em português e sem assinatura, pull request; **sem merge sem aprovação**).
- Preservar alterações não commitadas do usuário; adicionar arquivos ao commit pelo nome.
- **Não inventar nomes de classes ou métodos:** conferir no código antes de citar ou chamar.
- **Ambiguidade de negócio deve ser perguntada**, não presumida.
- Não registrar senhas ou segredos em documentação, código novo ou commits. O repositório remoto é público (intencional).
- Arquivos em `uploads/` são dados enviados à aplicação (pasta ignorada pelo `.gitignore`; dois PDFs antigos seguem versionados): não commitar.
