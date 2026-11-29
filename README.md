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

O `.env` é ignorado pelo git. A aplicação o carrega por `spring.config.import`, a partir do **diretório de trabalho** (rode os comandos na raiz do projeto; na IDE, mantenha a raiz como *working directory*). Variáveis de ambiente do sistema têm prioridade sobre o arquivo. O arquivo segue o formato `.properties`: `CHAVE=valor`, sem aspas e com barra invertida duplicada.

### 2. Banco de dados

Para criar um banco novo com Docker (use a mesma senha definida no `.env`):

```bash
docker run -d --name homologacao-db -e POSTGRES_DB=homologacao_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=defina-sua-senha -p 5432:5432 postgres:18.2
```

Em um banco vazio não há mais nada a fazer: o Flyway cria o schema na primeira execução.

#### Banco criado antes do Flyway (uma única vez)

Bancos gerados pela versão anterior (`ddl-auto=update`) já têm as tabelas e uma `flyway_schema_history` **vazia**. Com essa tabela presente, o Flyway tenta executar a `V1__baseline.sql` (mesmo com *baseline* ligado) e falha com `relation "partners" already exists`; a transação é desfeita e nada muda. Troque `<container>` pelo nome do seu container (no Git Bash, antes, `export MSYS_NO_PATHCONV=1` para os caminhos `/tmp` não serem convertidos):

1. Faça backup (ele contém dados pessoais: guarde-o fora do repositório):
   ```bash
   docker exec <container> pg_dump -U postgres -d homologacao_db -Fc -f /tmp/backup.dump
   docker cp <container>:/tmp/backup.dump ../homologacao-backup.dump
   ```
2. Confirme que o histórico está vazio. O resultado deve ser `0`; se não for, **pare**:
   ```bash
   docker exec <container> psql -U postgres -d homologacao_db -c "select count(*) from flyway_schema_history"
   ```
3. Remova a tabela vazia:
   ```bash
   docker exec <container> psql -U postgres -d homologacao_db -c "drop table flyway_schema_history"
   ```
4. No `.env`, ative `FLYWAY_BASELINE_ON_MIGRATE=true` e execute a aplicação. O Flyway registra a versão 1 como *baseline*, sem executar o script nem alterar dados.
5. **Remova essa linha** do `.env`.

A opção fica desligada por padrão porque, ligada, marca **qualquer** banco não vazio e sem histórico como já estando na versão 1. Apontada para o banco errado, criaria nele a tabela de histórico e aplicaria as migrações seguintes. O `ddl-auto=validate` impede a aplicação de subir se o schema não corresponder às entidades, mas só atua depois do Flyway.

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

Exigem apenas o JDK 21 e o Docker em execução. O Testcontainers cria um PostgreSQL 18 descartável, aplica as migrações e o remove ao final; o banco local não é usado. O mesmo comando roda no GitHub Actions (`.github/workflows/ci.yml`) em pull requests e em pushes para `develop` e `main`.

### Configuração

| Variável / propriedade | Padrão | Descrição |
|---|---|---|
| `DB_URL` | obrigatória | URL JDBC do banco |
| `DB_USERNAME` | obrigatória | Usuário do banco |
| `DB_PASSWORD` | obrigatória | Senha do banco |
| `FLYWAY_BASELINE_ON_MIGRATE` | `false` | Somente na adoção do Flyway em um banco já existente |
| `spring.jpa.hibernate.ddl-auto` | `validate` | O Hibernate apenas confere o schema |
| `file.upload-dir` | `uploads` | Diretório onde os arquivos enviados são salvos |

### Mudanças de schema

Toda mudança entra em uma nova migração em `src/main/resources/db/migration` (`V2__descricao.sql`, `V3__...`). Não edite uma migração já aplicada.

## Domínio

| Entidade | Descrição |
|---|---|
| `Partner` | Empresa parceira: razão social, CNPJ, status (`PENDING`, `APPROVED`, `REJECTED`) |
| `PartnerEmployee` | Funcionário do parceiro: nome, CPF (único), cargo, status |
| `DocumentType` | Tipo de documento (ex.: ASO, NR-35) e se é **obrigatório** |
| `Document` | Arquivo enviado: tipo, validade, status |
| `DocumentHistory` | Histórico de mudanças de status de um documento |
| `PartnerEmployeeHistory` | Histórico de mudanças de status de um funcionário |

### Status

- **Funcionário:** `PENDING_DOCUMENTS` → `HOMOLOGATED` → `ACTIVE` / `INACTIVE`
- **Documento:** `UNDER_REVIEW` → `VALID` / `REJECTED` (`EXPIRED` também existe no enum)

## Fluxo de homologação

1. Cadastrar o parceiro (`POST /partners`).
2. Cadastrar os tipos de documento, marcando quais são obrigatórios (`POST /document-types`).
3. Cadastrar o funcionário no parceiro (`POST /employees/{partnerId}`). Ele começa como `PENDING_DOCUMENTS`.
4. Enviar os documentos (`POST /documents/upload`). Cada documento entra como `UNDER_REVIEW`.
5. Revisar cada documento (`PATCH /documents/{id}/status`) como `VALID` ou `REJECTED`. A mudança fica registrada no histórico.
6. **Homologação automática:** a cada revisão, o sistema verifica se existe um documento `VALID` para **cada** tipo obrigatório. Se existir, o funcionário passa para `HOMOLOGATED` e a mudança fica registrada no histórico.
7. Ativar o funcionário (`PATCH /employees/{id}/status` com `ACTIVE`).

### Regras de negócio

- Só é possível **ativar** um funcionário que já esteja `HOMOLOGATED`.
- Não é possível **excluir documentos** de um funcionário já homologado.
- Toda mudança de status (documento ou funcionário) gera um registro de histórico.
- Os arquivos são salvos com nome UUID; o nome original é preservado para o download. Há proteção contra path traversal.

## Endpoints

### Parceiros — `/partners`
| Método | Rota | Descrição |
|---|---|---|
| GET | `/partners` | Lista parceiros |
| POST | `/partners` | Cria parceiro |

### Funcionários — `/employees`
| Método | Rota | Descrição |
|---|---|---|
| POST | `/employees/{partnerId}` | Cria funcionário no parceiro (`{ "name", "cpf" }`, CPF com 11 dígitos) |
| GET | `/employees?status=` | Lista funcionários, com filtro opcional por status |
| GET | `/employees/{id}` | Detalhes do funcionário com documentos e histórico |
| GET | `/employees/pending-review` | Funcionários com documentos aguardando revisão |
| PATCH | `/employees/{id}/status` | Altera o status (`{ "status", "observation" }`) |

### Tipos de documento — `/document-types`
| Método | Rota | Descrição |
|---|---|---|
| POST | `/document-types` | Cria tipo de documento |
| GET | `/document-types` | Lista tipos |
| GET | `/document-types/{id}` | Busca tipo por ID |
| GET | `/document-types/required` | Lista apenas os obrigatórios |
| DELETE | `/document-types/{id}` | Remove tipo |

### Documentos — `/documents`
| Método | Rota | Descrição |
|---|---|---|
| POST | `/documents/upload` | Upload multipart (`employeeId`, `typeId`, `file`) |
| GET | `/documents/employee/{employeeId}` | Documentos de um funcionário |
| PATCH | `/documents/{id}/status?status=&observation=` | Revisa o documento e dispara a verificação de homologação |
| GET | `/documents/download/{id}` | Download do arquivo com o nome original |
| DELETE | `/documents/{id}` | Remove o documento e o arquivo (bloqueado se o funcionário estiver homologado) |

## Tratamento de erros

O `GlobalExceptionHandler` devolve todos os erros no formato `ApiError`:

- `ResourceNotFoundException` / `FileNotFoundException` → 404
- `BlockedActionException` → violação de regra de negócio
- `FileStorageException` → falha ao gravar ou remover arquivos
- Erros de validação dos DTOs (`@Valid`)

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
└── services/       # Regras de negócio e armazenamento de arquivos
```

## Limitações conhecidas / próximos passos

- **Sem autenticação:** o `SecurityConfig` libera todas as rotas (`permitAll`) e o CSRF está desabilitado.
- **Expiração de documentos:** o campo `expirationDate` existe, mas ainda não há rotina que marque documentos como `EXPIRED`.
