# Padrão do time

Fluxo de trabalho da Homologação API. O time: o dono do projeto, o Claude (assistente de desenvolvimento, que coordena e responde pelo repositório) e o Gemini (colaborador consultivo, seção 7).

Projeto didático, sem empresa ou pessoas reais, desenvolvido com as melhores práticas de mercado. O repositório é público de propósito.

## 1. Tarefas e quadro

- Toda tarefa é uma **issue** do GitHub, acompanhada no GitHub Project **Homologação API**.
- Colunas: **Backlog · A fazer · Em andamento · Em revisão · Feito**.

| Coluna | Significado |
|---|---|
| Backlog | Ainda não priorizada, ou travada por uma decisão |
| A fazer | Pronta para começar, com critérios de aceite |
| Em andamento | Branch criada |
| Em revisão | Pull request aberto, aguardando revisor e CI |
| Feito | Merge conferido na branch de destino |

## 2. Identificador e branches

- Formato: **`DEV-N`**, o número da issue, sem zeros à esquerda (issue #7 → `DEV-7`). A numeração pode ter saltos, porque issues e pull requests dividem a mesma sequência.
- Uma issue, uma branch, um pull request.

| Branch | Papel | Como recebe código |
|---|---|---|
| `main` | Versão estável | Pull request de `develop` |
| `develop` | Integração | Pull request de uma `DEV-N` |
| `DEV-N` | Uma tarefa | Sai de `develop` atualizada |

- Não abrir pull request com base em outra branch de tarefa. Esperar o merge da anterior.
- Correção pequena e isolada entra na próxima tarefa que tocar a mesma área.

## 3. Commits

- Commits completos: um por entrega coerente, sem fragmentar.
- Uma linha curta em português: `<tipo>: <o que muda>`, com tipo `feat`, `fix`, `refactor`, `test`, `docs` ou `chore`. Detalhes vão no pull request.
- **Sem assinatura do Claude** (`Co-Authored-By` ou similar) em commits e pull requests.
- Adicionar arquivos pelo nome. Nunca commitar `.env`, segredos, `target/` ou `uploads/`.

## 4. Pull requests

- Título igual ao do commit. A descrição traz: o que muda, decisões, como foi verificado, pendências e `Closes #N`.
- `Closes #N` só fecha a issue automaticamente no merge para a branch padrão (`main`). No merge para `develop`, fechar a issue e mover o card.
- Antes do merge, o agente **`revisor-codigo`** (`.claude/agents/revisor-codigo.md`) revisa o pull request. Ele é acionado **assim que cada PR é aberto**, sem precisar pedir, em todos os repositórios do projeto, e de novo quando houver commits novos. O veredito é registrado em um comentário no PR.
- Com o revisor aprovando o commit exato do PR e o **CI verde**, o merge em `develop` é feito automaticamente (exceto nos casos que exigem o dono do projeto, abaixo): a issue é fechada, o dono do projeto recebe o resumo e a próxima tarefa começa. Revisor reprovando ou CI vermelho: corrigir e revisar de novo.
- Continuam exigindo o dono do projeto: decisão de negócio ambígua, desenho da Fase 4 (antes de implementar), mudança no banco dele, ação destrutiva e promoção de `develop` para `main`.
- **Mudanças de regra não têm merge automático:** exigem o "ok" do dono do projeto as mudanças no CI (`.github/workflows/**`), no revisor (`.claude/agents/**`), na proteção de branch e nas regras de trabalho, merge e revisão deste documento ou do `CLAUDE.md`. Atualizar, nesses dois documentos, a descrição do código (arquitetura, rotas, comandos, riscos) segue com merge automático.
- Depois do merge, conferir que o código chegou à branch de destino.

## 5. CI/CD (GitHub Actions)

- CI (a partir da Fase 1): `./mvnw verify` em pull requests e em pushes para `develop` e `main`.
- CD (Fase 8): imagem Docker publicada no GitHub Container Registry a cada versão na `main`.
- Proteção de `main` e `develop`: **ativa desde 2026-11-29**, com pull request e check `build-and-test` verde obrigatórios, valendo também para administradores.

## 6. Pronto para revisão

- Critérios de aceite da issue atendidos.
- Testes passando.
- Toda mudança de status (documento ou funcionário) continua gerando histórico.
- Toda mudança de schema é uma migração Flyway (a partir da Fase 1).
- Decisão de negócio ambígua foi perguntada, não presumida.
- Documentação atualizada.

## 7. Gemini (colaborador consultivo)

O Gemini, usado pela Antigravity CLI (`agy`), apoia o desenvolvimento a pedido do dono do projeto. Contexto e limites dele em [AGENTS.md](AGENTS.md).

- Começa **somente com revisão e propostas**: segunda revisão, opinião de desenho, casos de teste e propostas de código em texto ou diff.
- Depois poderá assumir **tarefas pequenas de código** em uma pasta separada (cópia ou worktree isolado), e a mudança é revisada antes de entrar.
- É acionado em **cópia isolada, contendo apenas arquivos versionados**: sem `.env`, backups de banco ou arquivos enviados à aplicação (`uploads/`, inclusive os antigos que seguem versionados).
- Nunca usar `--dangerously-skip-permissions`.
- O parecer dele **não substitui** o `revisor-codigo` nem o CI.
