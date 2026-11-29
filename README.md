# Homologação API

API REST para **homologação de funcionários de empresas parceiras** (terceirizadas). O sistema permite cadastrar parceiros e seus funcionários, receber os documentos de cada funcionário, revisá-los e **homologar automaticamente** o funcionário assim que todos os documentos obrigatórios forem aprovados. Depois de homologado, o funcionário pode ser ativado.

## Stack

- Java 21 + Spring Boot (Web, Data JPA, Validation, Security)
- PostgreSQL 18, com schema versionado pelo Flyway
- Testcontainers (PostgreSQL) nos testes
- Swagger / OpenAPI via springdoc
- Lombok
- Armazenamento de arquivos em disco local (`uploads/`)

## Como rodar

### Pré-requisitos
- JDK 21 (`JAVA_HOME` apontando para ele)
- Docker em execução (para o PostgreSQL local e para os testes)
- PostgreSQL 18 acessível, com o banco `homologacao_db`

Para usar o JDK 21 apenas no terminal atual, sem mudar a configuração da máquina:

```bash
export JAVA_HOME="/c/caminho/do/jdk-21"       # Git Bash, Linux, macOS
$env:JAVA_HOME = "C:\caminho\do\jdk-21"       # PowerShell
```

### 1. Configurar as credenciais

Copie `.env.example` para `.env` na raiz do projeto e ajuste os valores:

```bash
cp .env.example .env
```

O `.env` é ignorado pelo git. A aplicação o carrega por `spring.config.import`, a partir do **diretório de trabalho** (rode os comandos na raiz do projeto; na IDE, mantenha a raiz como *working directory*). Variáveis de ambiente do sistema têm prioridade sobre o arquivo. O arquivo segue o formato `.properties`: `CHAVE=valor`, sem aspas e com barra invertida duplicada. Ele é lido como **ISO-8859-1**: um arquivo salvo em UTF-8 corrompe caracteres acentuados (a autenticação falha, por exemplo). Nesses casos, use o escape Unicode (`\u00e7` para `ç`) ou prefira senhas somente com caracteres ASCII.

### 2. Banco de dados

Para criar um banco novo com Docker (use a mesma senha definida no `.env`):

```bash
docker run -d --name homologacao-db -e POSTGRES_DB=homologacao_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=defina-sua-senha -p 5432:5432 postgres:18.2
```

Em um banco vazio não há mais nada a fazer: o Flyway cria o schema na primeira execução.

#### Banco criado antes do Flyway (uma única vez)

Bancos gerados pela versão anterior (`ddl-auto=update`) já têm as tabelas e uma `flyway_schema_history` **vazia**. Com essa tabela presente, o Flyway tenta executar a `V1__baseline.sql` (mesmo com *baseline* ligado) e falha com `relation "partners" already exists`; a transação é desfeita e nada muda.

Antes de começar:

- pare a aplicação e rode os comandos na raiz do projeto;
- troque `<container>` pelo nome do seu container e `AAAAMMDD-HHMM` pela data e hora atuais;
- no Git Bash, rode `export MSYS_NO_PATHCONV=1` para os caminhos `/tmp` não serem convertidos;
- se **qualquer** comando terminar com erro, **pare** e não siga para o próximo;
- antes de **repetir** o procedimento (ou um passo dele), remova os bancos temporários que tenham ficado de uma tentativa anterior. Eles são apenas cópias; **nunca** remova o `homologacao_db`:
  ```bash
  docker exec <container> dropdb -U postgres --if-exists homologacao_verificacao
  docker exec <container> dropdb -U postgres --if-exists homologacao_referencia
  ```

1. Faça o backup, copie-o para fora do repositório (ele contém dados pessoais) e apague o arquivo de dentro do container. Se o `pg_dump` ou o `docker cp` falhar, **pare**:
   ```bash
   docker exec <container> pg_dump -U postgres -d homologacao_db -Fc -f /tmp/homologacao-AAAAMMDD-HHMM.dump
   docker cp <container>:/tmp/homologacao-AAAAMMDD-HHMM.dump ../homologacao-AAAAMMDD-HHMM.dump
   docker exec <container> rm /tmp/homologacao-AAAAMMDD-HHMM.dump
   ```
2. Verifique o backup **copiado**, restaurando-o em um banco temporário. O `pg_restore` deve terminar sem erro e as contagens das seis tabelas devem ser iguais nos dois bancos:
   ```bash
   docker cp ../homologacao-AAAAMMDD-HHMM.dump <container>:/tmp/verificar.dump
   docker exec <container> createdb -U postgres homologacao_verificacao
   docker exec <container> pg_restore -U postgres --exit-on-error -d homologacao_verificacao /tmp/verificar.dump
   docker exec <container> psql -U postgres -d homologacao_db -c "select (select count(*) from partners), (select count(*) from partner_employees), (select count(*) from partner_employee_history), (select count(*) from documents), (select count(*) from document_history), (select count(*) from document_types)"
   docker exec <container> psql -U postgres -d homologacao_verificacao -c "select (select count(*) from partners), (select count(*) from partner_employees), (select count(*) from partner_employee_history), (select count(*) from documents), (select count(*) from document_history), (select count(*) from document_types)"
   docker exec <container> dropdb -U postgres homologacao_verificacao
   docker exec <container> rm /tmp/verificar.dump
   ```
3. Confirme que o histórico está vazio. O resultado deve ser `0`; se não for, **pare**:
   ```bash
   docker exec <container> psql -U postgres -d homologacao_db -c "select count(*) from flyway_schema_history"
   ```
4. Compare o schema do banco com o da `V1`. O *baseline* não executa o script, e o `ddl-auto=validate` confere **apenas tabelas, colunas e tipos**: restrições `unique`, chaves estrangeiras e `check` ausentes ou diferentes passam despercebidas.
   ```bash
   docker exec <container> pg_dump -U postgres -d homologacao_db --schema-only -T flyway_schema_history --restrict-key=comparacao -f /tmp/schema_atual.sql
   docker cp src/main/resources/db/migration/V1__baseline.sql <container>:/tmp/V1__baseline.sql
   docker exec <container> createdb -U postgres homologacao_referencia
   docker exec <container> psql -U postgres -d homologacao_referencia -v ON_ERROR_STOP=1 -q -f /tmp/V1__baseline.sql
   docker exec <container> pg_dump -U postgres -d homologacao_referencia --schema-only -T flyway_schema_history --restrict-key=comparacao -f /tmp/schema_v1.sql
   docker exec <container> diff /tmp/schema_atual.sql /tmp/schema_v1.sql
   docker exec <container> dropdb -U postgres homologacao_referencia
   docker exec <container> rm /tmp/schema_atual.sql /tmp/schema_v1.sql /tmp/V1__baseline.sql
   ```
   O `diff` não deve mostrar nada (ele termina com erro quando há diferenças; os dois últimos comandos são só limpeza e podem ser executados de qualquer forma). Em um banco que já foi restaurado de um backup, é esperado que as linhas `CHECK` apareçam escritas de outra forma (`ARRAY[('A'::character varying)::text, ...]` em vez de `(ARRAY['A'::character varying, ...])::text[]`), desde que os valores sejam os mesmos. Qualquer outra diferença: **pare**.
5. Remova a tabela vazia:
   ```bash
   docker exec <container> psql -U postgres -d homologacao_db -c "drop table flyway_schema_history"
   ```
6. Confira se há CNPJs repetidos (ver [CNPJ único](#cnpj-único-migração-v2)). O resultado deve ser vazio; se não for, corrija os cadastros antes de continuar.
7. Confira se a `DB_URL` (no `.env` ou no ambiente) aponta para o banco que você acabou de preparar e execute a aplicação **uma vez** com a opção passada só no comando. Não a grave no `.env`.

   PowerShell (depois de ver a aplicação subir, encerre com `Ctrl+C`; o bloco `finally` remove a variável mesmo se a execução falhar ou for interrompida):
   ```powershell
   $env:FLYWAY_BASELINE_ON_MIGRATE = "true"
   try {
       .\mvnw.cmd spring-boot:run
   } finally {
       Remove-Item Env:FLYWAY_BASELINE_ON_MIGRATE
   }
   ```
   Git Bash, Linux, macOS (a variável vale apenas para esse comando):
   ```bash
   FLYWAY_BASELINE_ON_MIGRATE=true ./mvnw spring-boot:run
   ```
   O Flyway registra a versão 1 como *baseline*, sem executar o script nem alterar dados, e em seguida aplica as migrações posteriores (a `V2` cria o índice de CNPJ único, também sem alterar dados). As próximas execuções são feitas sem a variável. Se uma migração posterior falhar, o *baseline* continua registrado: corrija a causa e execute novamente **sem** a variável.

#### CNPJ único (migração V2)

A `V2__cnpj_unico.sql` impede dois parceiros com o mesmo CNPJ, ignorando a pontuação (`12.345.678/0001-95` e `12345678000195` são o mesmo CNPJ). Ela é aplicada automaticamente na próxima execução. Se já houver repetidos, a migração **falha sem apagar ou alterar linhas** e a aplicação não sobe. Para localizá-los (somente leitura):

```bash
docker exec <container> psql -U postgres -d homologacao_db -c "select nullif(upper(regexp_replace(cnpj, '[^0-9A-Za-z]', '', 'g')), '') as cnpj_sem_mascara, count(*), array_agg(id order by id) as ids from partners group by 1 having count(*) > 1 and nullif(upper(regexp_replace(cnpj, '[^0-9A-Za-z]', '', 'g')), '') is not null"
```

Decida qual cadastro está correto antes de alterar qualquer dado (há funcionários ligados aos parceiros), faça o backup e só então corrija.

#### Restaurar o backup

Restaure em um banco **novo**, e não por cima do existente (isso gera erros e deixa o resultado misturado):

```bash
docker cp ../homologacao-AAAAMMDD-HHMM.dump <container>:/tmp/restaurar.dump
docker exec <container> createdb -U postgres homologacao_db_restaurado
docker exec <container> pg_restore -U postgres --exit-on-error -d homologacao_db_restaurado /tmp/restaurar.dump
docker exec <container> rm /tmp/restaurar.dump
```

Depois, aponte a `DB_URL` para `homologacao_db_restaurado`. O backup feito no passo 1 traz a `flyway_schema_history` vazia, então repita o procedimento a partir do passo 3, usando o nome do banco restaurado.

#### Baseline aplicado no banco errado

A opção fica desligada por padrão porque, ligada, marca **qualquer** banco não vazio e sem histórico como já estando na versão 1: cria nele a `flyway_schema_history` e aplica as migrações posteriores à `V1`. O `ddl-auto=validate` só atua depois disso; se a aplicação falhar na `V2` (`relation "partners" does not exist`) ou com `Schema-validation: missing table`, o histórico já terá sido criado.

1. No log, a linha `Database: jdbc:postgresql://...` mostra qual banco foi alterado. Confira o conteúdo do histórico nele:
   ```bash
   docker exec <container> psql -U postgres -d <banco-errado> -c "select installed_rank, version, type, installed_on from flyway_schema_history order by installed_rank"
   ```
2. Somente se **todas** as linhas tiverem `installed_on` no momento da execução indevida e forem a do tipo `BASELINE`, sozinha ou acompanhada apenas da versão `2`, desfaça a execução. Se houver a linha da versão `2`, remova antes o índice que ela criou:
   ```bash
   docker exec <container> psql -U postgres -d <banco-errado> -c "drop index uk_partners_cnpj"
   ```
   Depois, remova a tabela:
   ```bash
   docker exec <container> psql -U postgres -d <banco-errado> -c "drop table flyway_schema_history"
   ```
   Com outras linhas, **não remova nada**: há migrações registradas ou o histórico já existia; analise antes de qualquer mudança.
3. Corrija a `DB_URL`.

### 3. Executar

```bash
./mvnw spring-boot:run        # Git Bash, Linux, macOS
.\mvnw.cmd spring-boot:run    # Windows (PowerShell)
```

A API sobe em `http://localhost:8080` e a documentação interativa fica em **`http://localhost:8080/swagger`**.

### Testes

```bash
./mvnw verify
```

Exigem apenas o JDK 21 e o Docker em execução. O Testcontainers cria um PostgreSQL 18 descartável, aplica as migrações e o remove ao final; os testes atuais não usam o banco local. Um `@SpringBootTest` sem `@Import(TestcontainersConfiguration.class)` falha por apontar para um host inválido, **exceto** se houver `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` ou `SPRING_DATASOURCE_PASSWORD` no ambiente: nesse caso, ele pode conectar no banco externo (ver limitações). O mesmo comando roda no GitHub Actions (`.github/workflows/ci.yml`) em pull requests e em pushes para `develop` e `main`.

### Configuração

| Variável / propriedade | Padrão | Descrição |
|---|---|---|
| `DB_URL` | obrigatória | URL JDBC do banco |
| `DB_USERNAME` | obrigatória | Usuário do banco |
| `DB_PASSWORD` | obrigatória | Senha do banco |
| `FLYWAY_BASELINE_ON_MIGRATE` | `false` | Somente na adoção do Flyway em um banco já existente, passada apenas no comando |
| `spring.jpa.hibernate.ddl-auto` | `validate` | O Hibernate apenas confere tabelas, colunas e tipos (não confere `unique`, chaves estrangeiras nem `check`) |
| `file.upload-dir` | `uploads` | Diretório onde os arquivos enviados são salvos |

### Mudanças de schema

Toda mudança entra em uma nova migração em `src/main/resources/db/migration` (`V2__descricao.sql`, `V3__...`). Não edite uma migração já aplicada.

## Domínio

| Entidade | Descrição |
|---|---|
| `Partner` | Empresa parceira: razão social, CNPJ (único), status (`PENDING`, `APPROVED`, `REJECTED`) |
| `PartnerEmployee` | Funcionário do parceiro: nome, CPF (único), cargo, status |
| `DocumentType` | Tipo de documento (ex.: ASO, NR-35) e se é **obrigatório** |
| `Document` | Arquivo enviado: tipo, validade, status |
| `DocumentHistory` | Histórico de mudanças de status de um documento |
| `PartnerEmployeeHistory` | Histórico de mudanças de status de um funcionário |

### Status

- **Funcionário:** `PENDING_DOCUMENTS` ⇄ `HOMOLOGATED` → `ACTIVE` (com retorno automático a `PENDING_DOCUMENTS` se deixar de estar elegível), além de `INACTIVE` (a partir de qualquer outro status, com retorno via reativação para `HOMOLOGATED` ou `PENDING_DOCUMENTS`).
- **Documento:** `UNDER_REVIEW` → `VALID` ou `REJECTED`, e `VALID` → `REJECTED`. `REJECTED` e `EXPIRED` são finais (não podem ser alterados nem voltar a `UNDER_REVIEW`).

## Fluxo de homologação

1. Cadastrar o parceiro (`POST /partners`). Ele começa como `PENDING`.
2. Cadastrar os tipos de documento, marcando quais são obrigatórios (`POST /document-types`).
3. Cadastrar o funcionário no parceiro (`POST /partners/{partnerId}/employees`). Ele começa como `PENDING_DOCUMENTS`.
4. Enviar os documentos (`POST /documents/upload`). Cada documento entra como `UNDER_REVIEW`.
5. Revisar cada documento (`PATCH /documents/{id}/status`) como `VALID` ou `REJECTED`; a rejeição exige uma observação (exposta na resposta dos documentos). A mudança fica registrada no histórico. Se um documento for rejeitado, um novo upload do mesmo tipo cria outro documento em `UNDER_REVIEW` e mantém o rejeitado.
6. **Homologação e reavaliação automática:** o funcionário é elegível quando existe **ao menos um** tipo obrigatório e um documento `VALID` para **cada** tipo obrigatório (sem tipo obrigatório cadastrado, ninguém é elegível). Na mesma transação após revisão ou exclusão de documento e criação ou exclusão de tipo de documento, `PENDING_DOCUMENTS` elegível passa a `HOMOLOGATED`, e `HOMOLOGATED` ou `ACTIVE` não elegível retorna para `PENDING_DOCUMENTS`, gravando histórico. Funcionários `INACTIVE` nunca mudam de status automaticamente.
7. Ativar (`PATCH /employees/{id}/status` com `ACTIVE`, revalidando a elegibilidade), inativar (`PATCH /employees/{id}/status` com `INACTIVE`) ou reativar (`POST /employees/{id}/reactivation`).

### Regras de negócio

- A homologação (`HOMOLOGATED`) é **somente automática**. `PATCH /employees/{id}/status` aceita apenas `ACTIVE` (partindo de `HOMOLOGATED` e revalidando a elegibilidade; se falhar, responde 403 sem alterar nada) e `INACTIVE` (partindo de qualquer outro status), recusando `HOMOLOGATED`, `PENDING_DOCUMENTS` e a repetição do status atual com 403.
- A **reativação** (`POST /employees/{id}/reactivation`) é permitida somente para funcionários `INACTIVE` e define o novo status como `HOMOLOGATED` ou `PENDING_DOCUMENTS` conforme a elegibilidade atual, registrando histórico.
- A **exclusão de documentos** só é permitida se o documento estiver em `UNDER_REVIEW`, sem registros de histórico em `DocumentHistory` e se o funcionário não estiver `HOMOLOGATED`, reavaliando o funcionário na mesma transação. O arquivo físico só é apagado após o commit da transação.
- Não é possível **excluir tipos de documento** que possuam documentos vinculados; criar ou excluir tipos reavalia os funcionários na mesma transação.
- A revisão aceita somente `VALID` ou `REJECTED` (em `REJECTED` a observação é obrigatória; `UNDER_REVIEW` e `EXPIRED` no corpo recebem 400) e permite apenas `UNDER_REVIEW` → `VALID` ou `REJECTED`, e `VALID` → `REJECTED`. `REJECTED` e `EXPIRED` são finais; repetir o status atual é bloqueado com 403.
- Em caso de rejeição, o reenvio (`POST /documents/upload` do mesmo tipo) cria um novo documento e preserva o documento rejeitado.
- Não há dois parceiros com o mesmo CNPJ nem dois funcionários com o mesmo CPF.
- Toda mudança efetiva de status (documento ou funcionário) gera um registro de histórico; quando não há mudança de status, nenhum histórico é gerado.
- Os arquivos são salvos com nome UUID; o nome original é preservado para o download. Há proteção contra path traversal.

## Endpoints

### Parceiros — `/partners`
| Método | Rota | Descrição |
|---|---|---|
| GET | `/partners` | Lista parceiros, paginado |
| POST | `/partners` | Cria parceiro (`{ "companyName", "cnpj" }`); `id` e status enviados são ignorados |
| POST | `/partners/{partnerId}/employees` | Cria funcionário no parceiro (`{ "name", "cpf", "position" }`) |

### Funcionários — `/employees`
| Método | Rota | Descrição |
|---|---|---|
| GET | `/employees?status=` | Lista funcionários, paginado, com filtro opcional por status |
| GET | `/employees/{id}` | Detalhes do funcionário com documentos e histórico |
| GET | `/employees/pending-review` | Funcionários com documentos aguardando revisão (sem paginação) |
| PATCH | `/employees/{id}/status` | Ativa (`ACTIVE`, de `HOMOLOGATED` elegível) ou inativa (`INACTIVE`, de qualquer outro status) (`{ "status", "observation" }`) |
| POST | `/employees/{id}/reactivation` | Reativa funcionário `INACTIVE` para `HOMOLOGATED` ou `PENDING_DOCUMENTS` conforme elegibilidade (`{ "observation" }` opcional) |

### Tipos de documento — `/document-types`
| Método | Rota | Descrição |
|---|---|---|
| POST | `/document-types` | Cria tipo de documento (`{ "name", "required" }`) e reavalia os funcionários; `id` enviado é ignorado |
| GET | `/document-types` | Lista tipos |
| GET | `/document-types/{id}` | Busca tipo por ID |
| GET | `/document-types/required` | Lista apenas os obrigatórios |
| DELETE | `/document-types/{id}` | Remove tipo (bloqueado se houver documentos vinculados) e reavalia os funcionários |

### Documentos — `/documents`
| Método | Rota | Descrição |
|---|---|---|
| POST | `/documents/upload` | Upload multipart (`employeeId`, `typeId`, `file`) |
| GET | `/documents/employee/{employeeId}` | Documentos de um funcionário |
| PATCH | `/documents/{id}/status` | Revisa o documento (`{ "status", "observation" }`) conforme transições permitidas e reavalia o funcionário |
| GET | `/documents/download/{id}` | Download do arquivo com o nome original |
| DELETE | `/documents/{id}` | Remove o documento, reavalia o funcionário e apaga o arquivo após o commit (somente em `UNDER_REVIEW`, sem histórico e se o funcionário não estiver homologado) |

## Validação dos dados

| Campo | Regra |
|---|---|
| `companyName`, `name`, `position` | Obrigatórios, até 255 caracteres |
| `required` (tipo de documento) | Obrigatório (booleano) |
| `cpf` | Obrigatório: 11 números, **sem máscara**, dígitos verificadores corretos, sem sequência repetida |
| `cnpj` | Obrigatório: 14 caracteres **sem máscara**, numérico ou alfanumérico (letras maiúsculas nas 12 primeiras posições, 2 dígitos numéricos no fim), dígitos verificadores corretos, sem sequência repetida |
| `status` da revisão de documento | Obrigatório: `VALID` ou `REJECTED` (`UNDER_REVIEW` e `EXPIRED` recebem 400) |
| `status` do funcionário (`PATCH`) | Obrigatório; aceita apenas `ACTIVE` ou `INACTIVE` (`HOMOLOGATED`, `PENDING_DOCUMENTS` e repetição do status atual recebem 403) |
| `observation` | Até 255 caracteres; obrigatória (não pode estar em branco) na rejeição de documento; opcional nas demais rotas (no `PATCH` de status e na reativação de funcionário, quando omitida ou em branco, é gravado um motivo padrão no funcionário e no histórico) |
| Status no JSON | Somente pelo nome (números são recusados) |

O dígito verificador do CNPJ segue o cálculo da Receita Federal para o formato alfanumérico (IN RFB 2.229/2024): módulo 11 com o valor de cada caractere igual ao código ASCII menos 48. Fontes: [perguntas e respostas da Receita Federal](https://www.gov.br/receitafederal/pt-br/centrais-de-conteudo/publicacoes/perguntas-e-respostas/cnpj/cnpj-alfanumerico.pdf) e [manual de cálculo do Serpro](https://serpro.gov.br/menu/noticias/videos/calculodvcnpjalfanaumerico.pdf).

Dados gravados antes dessas regras (CPF ou CNPJ com pontuação, funcionário sem cargo, documento sem nome original) continuam sendo lidos.

## Paginação

`GET /partners` e `GET /employees` aceitam `page` (começa em 0), `size` (padrão 20, máximo 100; valores maiores são reduzidos a 100) e `sort=campo,asc|desc` (padrão `id`; o `id` é sempre usado como desempate). Valores não numéricos em `page` ou `size` caem no padrão.

- Parceiros: `id`, `companyName`, `cnpj`, `partnerStatus`, `createdAt`
- Funcionários: `id`, `name`, `cpf`, `position`, `status`

```json
{ "content": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }
```

## Tratamento de erros

Os erros são devolvidos no formato `ApiError`:

```json
{ "timestamp": "...", "status": 400, "error": "Erro de Validação", "message": "...", "fields": [ { "field": "cpf", "message": "..." } ] }
```

`fields` é preenchido nos erros de validação do corpo; nos demais é `null`.

| Status | Situação |
|---|---|
| 400 | Validação, JSON ou enum inválido, parâmetro ausente ou de tipo errado, campo de ordenação não permitido |
| 403 | Regra de negócio violada (`BlockedActionException`) |
| 404 | Registro, arquivo ou rota inexistente |
| 405 / 415 | Método ou tipo de conteúdo não aceito |
| 409 | CNPJ ou CPF repetido, ou registro em uso (a mensagem do banco não é exposta) |
| 413 | Upload acima do limite |
| 500 | Falha de armazenamento ou erro inesperado (sem detalhes internos) |

## Estrutura do projeto

```
src/main/java/com/gestao/homologacao
├── config/         # Spring Security
├── controllers/    # Endpoints REST
├── dto/            # Objetos de entrada e saída
├── entities/       # Entidades JPA
├── enums/          # Status de parceiro, funcionário e documento
├── exceptions/     # Exceções e handler global
├── repositories/   # Spring Data JPA
├── services/       # Regras de negócio e armazenamento de arquivos
└── validation/     # Anotações de validação (CPF, CNPJ, revisão de documento)
```

## Limitações conhecidas / próximos passos

- **Sem autenticação:** o `SecurityConfig` libera todas as rotas (`permitAll`) e o CSRF está desabilitado.
- **Expiração de documentos:** o campo `expirationDate` existe, mas ainda não há rotina que marque documentos como `EXPIRED`.
- **Isolamento dos testes (pendência):** variáveis `SPRING_DATASOURCE_*` no ambiente sobrepõem a URL inválida da configuração de teste; um teste sem o container conectaria no banco externo e aplicaria as migrações nele.
- **CPF antigo com máscara:** a unicidade do CPF compara o texto gravado; um CPF antigo com pontuação não impede o cadastro do mesmo número sem pontuação.
