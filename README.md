# Homologação API

API REST para **homologação de funcionários de empresas parceiras** (terceirizadas). O sistema permite cadastrar parceiros e seus funcionários, receber os documentos de cada funcionário, revisá-los e **homologar automaticamente** o funcionário assim que todos os documentos obrigatórios forem aprovados. Depois de homologado, o funcionário pode ser ativado.

## Stack

- Java 17 + Spring Boot (Web, Data JPA, Validation, Security)
- PostgreSQL (H2 nos testes)
- Swagger / OpenAPI via springdoc
- Lombok
- Armazenamento de arquivos em disco local (`uploads/`)

## Como rodar

### Pré-requisitos
- JDK 17
- PostgreSQL acessível em `localhost:5432` com o banco `homologacao_db`

Exemplo com Docker:

```bash
docker run -d --name homologacao-db \
  -e POSTGRES_DB=homologacao_db \
  -e POSTGRES_USER=postgres \
  -e POSTGRES_PASSWORD=senha_forte \
  -p 5432:5432 postgres:16
```

### Executar

```bash
./mvnw spring-boot:run      # Linux/macOS
mvnw.cmd spring-boot:run    # Windows
```

A API sobe em `http://localhost:8080` e a documentação interativa fica em **`http://localhost:8080/swagger`**.

### Testes

```bash
./mvnw test
```

Os testes usam o perfil `test` (`application-test.properties`) com banco H2 em memória.

### Configuração

| Propriedade | Padrão | Descrição |
|---|---|---|
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/homologacao_db` | URL do banco |
| `spring.datasource.username` / `password` | `postgres` / `senha_forte` | Credenciais do banco |
| `spring.jpa.hibernate.ddl-auto` | `update` | Schema gerado pelo Hibernate |
| `file.upload-dir` | `uploads` | Diretório onde os arquivos enviados são salvos |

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
- **Credenciais no `application.properties`:** devem ir para variáveis de ambiente.
- **Expiração de documentos:** o campo `expirationDate` existe, mas ainda não há rotina que marque documentos como `EXPIRED`.
- **Migrações:** o Flyway está nas dependências, mas o schema ainda é gerado por `ddl-auto=update`.
