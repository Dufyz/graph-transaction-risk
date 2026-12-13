# integrador

Processo Java que mantém o PostgreSQL e o Neo4j sincronizados. Assina dois canais do Redis Pub/Sub e, com rotas do Apache Camel, traduz cada evento para o modelo canônico e grava no outro banco:

- `spd.pg.events` (cadastros do desktop) → Neo4j;
- `spd.neo.events` (cadastros da API) → PostgreSQL, por JDBC.

Eventos que falham vão para uma dead-letter (tabela `integracao.dead_letter` e canal `spd.dlq`) e são reprocessados periodicamente. O módulo não usa Spring: `IntegradorMain` monta tudo à mão. O mesmo módulo traz a carga de dados de demonstração e o simulador de latência da avaliação de risco.

Os contratos estão nos docs: formato dos eventos em [docs/esquema-eventos.md](../../docs/esquema-eventos.md), modelo canônico em [docs/modelo-canonico.md](../../docs/modelo-canonico.md), escritas no grafo em [docs/modelo-grafo.md](../../docs/modelo-grafo.md) e regras de IDs, ordem e idempotência em [docs/mapeamento-ids.md](../../docs/mapeamento-ids.md). Este README resume como o código os implementa.

> **Estado atual.** O integrador já trata os dois canais. O desktop publica em `spd.pg.events` e a risk-api publica `transaction.decided` em `spd.neo.events`, mas a API não publica cadastros: esses eventos chegam pelos testes ou publicados à mão (`redis-cli PUBLISH`). Ver [Limitações](#limitações).

## Pipeline

```mermaid
flowchart LR
    redis[("Redis<br/>spd.pg.events<br/>spd.neo.events")] --> escuta["EscutaRedis<br/>(1 thread de entrega)"]
    escuta -->|"direct:crud"| val["crud-entrada<br/>ValidadorEnvelope<br/>+ roteamento por canal"]
    val -->|"spd.pg.events"| pg2neo["pg-para-neo<br/>tradutor do desktop"]
    val -->|"spd.neo.events"| neo2pg["neo-para-pg<br/>tradutor da API"]
    pg2neo --> neo4j[("Neo4j")]
    neo2pg --> postgres[("PostgreSQL")]
    neo2pg -.->|"pgId no nó"| neo4j
    val & pg2neo & neo2pg -.->|"falha"| dlq["EncaminhadorDlq"]
    dlq --> tabela[("integracao.dead_letter")]
    dlq --> canal[["spd.dlq"]]
    tabela -->|"PENDENTE"| repro["Reprocessador"]
    repro -->|"direct:crud"| val
```

1. **Entrada.** A `EscutaRedis` assina os dois canais e entrega cada mensagem, como texto, ao endpoint `direct:crud`, com o canal no header `canal`. A entrega usa uma única thread, que preserva a ordem de chegada.
2. **Validação e roteamento** (rota `crud-entrada`). O `ValidadorEnvelope` converte o JSON em `CrudOperation` e rejeita JSON malformado, envelope incompleto e `schemaVersion` diferente de 1. Depois, um Content-Based Router manda o evento para a rota do canal.
3. **Desktop → Neo4j** (rota `pg-para-neo`): receptor idempotente (`eventId` já processado termina como `DUPLICADO`) → Message Router por `entityType` → tradutor do desktop (resolve os `pgId` em UUID) → escrita no Neo4j com controle de ordem → registro em `processed_event`.
4. **API → PostgreSQL** (rota `neo-para-pg`): receptor idempotente → tradutor da API → escrita no PostgreSQL em uma transação JDBC → `SET pgId` no nó do Neo4j → registro em `processed_event`. Detalhes em [docs/sincronizacao-api-postgres.md](../../docs/sincronizacao-api-postgres.md).
5. **Falhas.** Evento inválido vai direto para a dead-letter como `INVALIDO`. Qualquer outra exceção passa pelo retry com backoff exponencial e, esgotadas as tentativas, vai como `PENDENTE`. O `Reprocessador` reenvia as `PENDENTE` pela rota normal. Detalhes em [docs/tratamento-falhas.md](../../docs/tratamento-falhas.md).

### Eventos tratados

| Canal | `entityType` | `eventType` |
|---|---|---|
| `spd.pg.events` e `spd.neo.events` | `Customer` | `customer.created`, `customer.updated`, `customer.deleted` |
| | `Account` | `account.created`, `account.updated`, `account.deleted` |
| | `Device` | `device.created`, `device.updated`, `device.deleted` |
| | `AccountDevice` | `account_device.linked`, `account_device.unlinked` |
| | `Transaction` | `transaction.created` |
| `spd.neo.events` | `RiskDecision` | `transaction.decided`: upsert em `risk_decision` e regravação de `risk_decision_rule` |

Qualquer outro `entityType`, ou `eventType` que o tradutor não aceita, também vira `INVALIDO`.

## Estrutura

Pacotes em `br.ufg.inf.graphtransactionrisk.integrador`:

| Pacote | Papel | Classes principais |
|---|---|---|
| (raiz) | Ponto de partida: confere os bancos, sobe o Camel, assina o Redis e agenda o reprocessamento | `IntegradorMain` |
| `entrada` | Assinatura dos canais Redis e entrega ao Camel, numa única thread | `EscutaRedis` |
| `roteamento` | Rotas Camel: validação do envelope, roteamento por canal e por entidade, idempotência, retry e DLQ | `RotaRoteamento`, `ValidadorEnvelope`, `EscritaPlanejada`, `EventoInvalidoException` |
| `traducao` | Message Translators dos dois sentidos: evento → canônico → comandos Cypher ou escrita no PostgreSQL | `Tradutor`, `TradutorApi`, `Tradutores`, `Tradutor*`, `TradutorApi*`, `DadoInvalidoException` |
| `canonico` | Modelo canônico (records) | `Customer`, `Address`, `Account`, `Device`, `AccountDevice`, `Transaction`, `RiskDecision` |
| `mapeamento` | `pgId` ↔ UUID e controle de ordem por `last_occurred_at`; cria o schema `integracao` | `MapeadorIds`, `MapeadorIdsJdbc` |
| `idempotencia` | Eventos já processados (`integracao.processed_event`) | `RepositorioEventosProcessados`, `RepositorioEventosProcessadosJdbc` |
| `neo4j` | Escrita no Neo4j em uma transação por evento; restrições de unicidade; `pgId` dos nós criados pela API | `EscritorNeo4j`, `ComandoNeo4j` |
| `postgres` | Escrita no esquema de negócio do PostgreSQL (sentido API → PostgreSQL) | `EscritorNegocio`, `EscritorNegocioJdbc`, `EscritaNegocio`, exceções |
| `falhas` | Parâmetros do retry, dead-letter (tabela e `spd.dlq`) e reprocessamento | `ConfiguracaoFalhas`, `PoliticaRetry`, `EncaminhadorDlq`, `RepositorioDeadLetterJdbc`, `PublicadorDlqRedis`, `Reprocessador` |
| `massa` | Massa de demonstração e carga direta nos dois bancos; leitura das conexões (ambiente ou `.env`) | `GeradorMassa`, `DadosMassa`, `CargaDemo`, `ConfiguracaoMassa` |
| `simulador` | Simulador de transações e medição de latência da risk-api | `SimuladorLatencia`, `ConfiguracaoSimulador`, `ExecutorCarga`, `Relatorio` |

O schema do integrador (`id_mapping`, `processed_event`, `dead_letter`) está em `src/main/resources/db/schema-integracao.sql` e é criado na partida, se não existir.

## Como rodar

Pré-requisitos: Java 25, Maven 3.9, Docker e o arquivo `.env` na raiz (copie de `.env.example`). Na raiz do repositório:

```bash
docker compose up -d                        # PostgreSQL, Neo4j e Redis
mvn -pl apps/integrador -am install -DskipTests  # 1x: instala common e integrador no repositório local
```

O `install` é necessário porque os comandos abaixo rodam só o módulo `integrador` (`-pl apps/integrador`) e buscam o `common` no repositório Maven local.

As tabelas de negócio do PostgreSQL (`customer`, `account` etc.) são criadas pelo desktop (Hibernate, `hbm2ddl.auto=update`): abra o app desktop uma vez antes. O integrador cria só o schema `integracao`.

### Integrador

```bash
mvn -pl apps/integrador exec:java@integrador
```

Encerra com Ctrl+C. Se faltar senha ou algum serviço não estiver acessível na partida, registra o erro e sai com código 1.

| Variável | Padrão | Onde é lida |
|---|---|---|
| `REDIS_URI` | `redis://localhost:6379` | **só** no ambiente do processo (não no `.env`) |
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` / `POSTGRES_USER` | `localhost` / `5432` / `risco` / `risco` | ambiente ou `.env` |
| `POSTGRES_PASSWORD` | obrigatória | ambiente ou `.env` |
| `NEO4J_HOST` / `NEO4J_BOLT_PORT` / `NEO4J_USER` | `localhost` / `7687` / `neo4j` | ambiente ou `.env` |
| `NEO4J_PASSWORD` | obrigatória | ambiente ou `.env` |
| `INTEGRADOR_RETRY_MAX` | `3` | ambiente ou `.env` |
| `INTEGRADOR_RETRY_ATRASO_MS` | `200` | ambiente ou `.env` |
| `INTEGRADOR_RETRY_MULTIPLICADOR` | `2` | ambiente ou `.env` |
| `INTEGRADOR_RETRY_ATRASO_MAX_MS` | `2000` | ambiente ou `.env` |
| `INTEGRADOR_REPROCESSO_INTERVALO_S` | `30` | ambiente ou `.env` |
| `INTEGRADOR_REPROCESSO_LIMITE` | `10` | ambiente ou `.env` |

O `.env` é procurado a partir da pasta atual, subindo até a raiz do disco; vale o primeiro encontrado, e a variável de ambiente tem precedência sobre ele. As faixas válidas dos parâmetros `INTEGRADOR_*` estão em [docs/tratamento-falhas.md](../../docs/tratamento-falhas.md), seção 5; valor inválido faz o integrador sair na partida. Os tempos limite do driver do Neo4j (2 s de conexão, 1 s de novas tentativas internas) são fixos no código.

Para testar à mão, publique um evento no formato de [docs/esquema-eventos.md](../../docs/esquema-eventos.md) com `redis-cli PUBLISH spd.pg.events '<json>'` e acompanhe as falhas com `redis-cli SUBSCRIBE spd.dlq`.

### Carga de demonstração

```bash
mvn -pl apps/integrador exec:java@carga-demo
```

Grava a massa de demonstração **direto** no PostgreSQL e no Neo4j, sem passar pelo Redis nem pelo integrador. Lê `POSTGRES_*` e `NEO4J_*` como o integrador (as duas senhas são obrigatórias). Cada execução apaga a carga anterior (só os dados de demonstração, identificados por prefixo) e recria tudo com datas relativas a "agora". Detalhes em [docs/gerador-de-massa.md](../../docs/gerador-de-massa.md).

### Simulador de latência

```bash
mvn -pl apps/integrador exec:java@simulador -Dexec.args="contas=10000 taxas=10,50,100"
```

Precisa do Neo4j e da risk-api no ar. Lê `NEO4J_*` (só `NEO4J_PASSWORD` é obrigatória) e a URL da API de `API_URL` ou, na falta dela, `http://localhost:<API_PORT ou 8080>` (ambiente ou `.env`). Carrega uma massa com prefixo `sim` só no Neo4j, mede `POST /transactions/evaluate` e grava `resumo.md` e `amostras.csv` em `target/simulador`. As transações simuladas são removidas ao fim (a não ser com `manter=true`). Parâmetros, método e resultados em [docs/latencia.md](../../docs/latencia.md).

## Garantias

- **Idempotência por `eventId`.** O `eventId` é consultado em `integracao.processed_event` no início de cada rota; evento repetido termina como `DUPLICADO`, sem escrever. O registro só acontece no último passo, depois de a escrita terminar sem erro, então um evento que falhou pode ser reprocessado.
- **Ordem por `last_occurred_at`.** Para entidades com ID próprio, nos dois sentidos, a escrita só é aplicada se o `occurredAt` do evento for mais recente que o último aplicado (`integracao.id_mapping.last_occurred_at`); senão o evento termina como `OBSOLETO`. A marcação e a escrita formam uma unidade: se a escrita falhar, a marcação é desfeita. A decisão de risco, que não tem linha própria em `id_mapping`, é ordenada por `risk_decision.evaluated_at`.
- **Ordem de chegada.** A entrega ao Camel é feita por uma única thread, na ordem em que o Redis entregou.
- **Tudo ou nada por evento.** Os comandos Cypher de um evento rodam em uma única transação do Neo4j; a escrita no PostgreSQL roda em uma única transação JDBC.
- **Sem eco.** O PostgreSQL é escrito por JDBC, sem passar pelo desktop, e o `pgId` é gravado no Neo4j sem passar pela API. Nenhuma escrita do integrador gera evento de volta.
- **Retry com backoff.** Falhas transitórias (banco fora do ar, pai ainda não sincronizado) são repetidas com backoff exponencial: com os padrões, 3 retentativas, esperando 200, 400 e 800 ms. Eventos inválidos não são repetidos, nem violações de restrição do PostgreSQL ou decisões de risco com regra fora do catálogo (`SemRetry`).
- **DLQ persistente.** Esgotadas as tentativas, o evento é gravado em `integracao.dead_letter`, com o JSON original e o erro, e o envelope de falha é publicado em `spd.dlq`. Uma falha na própria DLQ é registrada em log e não derruba a rota nem a escuta.
- **Reprocessamento.** As dead letters `PENDENTE` são reenviadas pela rota normal na partida e depois a cada `INTEGRADOR_REPROCESSO_INTERVALO_S` (até 100 por ciclo, parando na primeira falha transitória). Viram `REPROCESSADO` em caso de sucesso e `ABANDONADO` depois de `INTEGRADOR_REPROCESSO_LIMITE` falhas.

## Limitações

- **Cadastros da API não são publicados.** A risk-api só publica `transaction.decided` em `spd.neo.events`. Os eventos de cadastro desse canal só chegam pelos testes ou à mão.
- **Catálogo de regras não é criado pelo integrador.** Uma decisão que cita código sem linha em `risk_rule` (exceto `TEMPO_ESGOTADO`) vai para a DLQ como `PENDENTE` e só é aplicada depois que a regra for cadastrada.
- **A avaliação mais recente vence.** Uma nova `transaction.decided` da mesma transação, com `evaluatedAt` mais recente, sobrescreve a `decision` que o analista tenha gravado na fila de revisão do desktop.
- **Redis Pub/Sub não guarda mensagens.** Eventos publicados com o integrador fora do ar, ou desconectado do Redis, se perdem; a DLQ só cobre o que o integrador recebeu. Na partida, se o Redis não responder, o integrador sai em vez de tentar de novo; depois de conectado, o Lettuce reconecta e reassina os canais sozinho.
- **`spd.dlq` é só publicado.** Nenhum módulo assina esse canal; sem um assinante (como `redis-cli SUBSCRIBE spd.dlq`), a mensagem se perde. O registro persistente é a tabela `integracao.dead_letter`.
- **O retry bloqueia a thread de entrega.** Enquanto um evento espera o backoff, os seguintes ficam parados (cerca de 5 s no pior caso, com os padrões). Por isso o retry é curto e quedas longas ficam com o reprocessamento.
- **Ordem de `account_device` não é controlada.** O vínculo conta–dispositivo não tem ID próprio nem linha em `id_mapping`: um `linked` atrasado pode recriar um vínculo removido ou sobrescrever as datas.
- **Reprocessador e entrega em paralelo.** O reprocessamento roda numa thread própria, ao mesmo tempo que a entrega normal; um evento reprocessado chega depois de eventos mais novos da mesma entidade (resolvido por `last_occurred_at`, exceto em `account_device`).
- **Relógios diferentes.** O `occurredAt` do desktop e o da API vêm de máquinas diferentes; edições quase simultâneas da mesma entidade nos dois lados podem ser ordenadas errado.
- **`REDIS_URI` não é lida do `.env`.** O `.env.example` define `REDIS_PORT` (porta do container), mas o integrador não a usa: com outra porta, defina `REDIS_URI` no ambiente.
- **Tabelas de negócio vêm do desktop.** Sem elas, as escritas do sentido API → PostgreSQL falham e os eventos vão para a DLQ como `PENDENTE`.
- **Dispositivo da transação fora do grafo.** O `devicePgId` de `transaction.created` é convertido em UUID, mas não é gravado no Neo4j: o [modelo do grafo](../../docs/modelo-grafo.md) ainda não define o vínculo transação–dispositivo.

Outras limitações (sem circuit breaker, Neo4j travado, evento repetido na entrada) estão em [docs/tratamento-falhas.md](../../docs/tratamento-falhas.md), seção 8, e [docs/sincronizacao-api-postgres.md](../../docs/sincronizacao-api-postgres.md), seção 8.

## Testes

Na raiz do repositório:

```bash
mvn -B -ntp -pl apps/integrador -am verify
```

- **Sem Docker:** testes unitários com Camel de verdade e dublês (repositórios em memória, Mockito para JDBC, driver do Neo4j e Lettuce): tradutores, validação do envelope, rotas, idempotência, retry e DLQ (`TratamentoFalhasRotaTest`), reprocessador, configuração, gerador de massa e simulador.
- **Com Docker (Testcontainers):** sobem `postgres:17-alpine`, `neo4j:5.26-community` e `redis:7-alpine` (uma vez por JVM de teste) e aplicam `db/schema-negocio.sql` e o schema `integracao`. São eles: `IntegradorPontaAPontaTest`, `SincronizacaoApiPontaAPontaTest`, `ConvergenciaFalhasTest` (Neo4j pausado → `PENDENTE` → reprocessado), `EscutaRedisIntegracaoTest`, `RepositorioDeadLetterJdbcIntegracaoTest`, `EscritorNegocioJdbcIntegracaoTest` e `CargaDemoIntegracaoTest`. Sem Docker, aparecem como pulados.

Os testes não usam o `.env` nem os bancos do `docker compose`. O relatório de cobertura fica em `apps/integrador/target/site/jacoco/index.html`.

JavaDoc (a saída fica em `apps/integrador/target/reports/apidocs/`):

```bash
mvn -B -ntp -pl apps/integrador -am -DskipTests package javadoc:javadoc
```
