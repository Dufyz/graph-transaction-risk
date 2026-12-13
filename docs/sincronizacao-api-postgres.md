# Sincronização API → PostgreSQL

Como o integrador leva ao PostgreSQL os cadastros feitos pela API e as decisões de risco do motor (`transaction.decided`). O sentido desktop → Neo4j (`spd.pg.events`) é descrito no [README do integrador](../apps/integrador/README.md); este documento trata do sentido contrário, `spd.neo.events` → PostgreSQL por JDBC, e do endereço do cliente, que passou a ir nos eventos dos dois lados.

O código fica em `integrador/.../integrador`: a rota em `roteamento/RotaRoteamento` (`neo-para-pg`), os tradutores em `traducao/TradutorApi*` e o escritor em `postgres/EscritorNegocioJdbc`.

## 1. Fluxo

```mermaid
flowchart LR
    api["API<br/>(grava o nó sem pgId)"] -- "spd.neo.events" --> ent["crud-entrada<br/>valida e roteia por canal"]
    ent --> dup{"eventId em<br/>processed_event?"}
    dup -- sim --> fimdup["DUPLICADO"]
    dup -- não --> trad["tradutor da API<br/>por entityType"]
    trad --> pg["EscritorNegocioJdbc<br/>1 transação no PostgreSQL"]
    pg --> set["SET n.pgId no nó<br/>(APLICADO ou OBSOLETO)"]
    set --> reg["registra em<br/>processed_event"]
    trad -- "dado inválido /<br/>entityType sem tradutor" --> inv["DLQ INVALIDO"]
    pg -- "pai não sincronizado" --> retry["retry → DLQ PENDENTE<br/>→ reprocessador"]
    pg -- "regra fora do catálogo<br/>(decisão de risco)" --> semretry["DLQ PENDENTE sem retry<br/>→ reprocessador"]
```

Rota `neo-para-pg`, com a mesma estrutura da `pg-para-neo`:

1. **`VerificadorDuplicata`** (receptor idempotente): `eventId` já em `processed_event` encerra a troca como `DUPLICADO`. A idempotência vale para os dois canais.
2. **Message Router por `entityType`**: `Customer`, `Account`, `Device`, `AccountDevice`, `Transaction` e `RiskDecision` (`transaction.decided`, seção 7) têm tradutor, registrados em `Tradutores.daApi()`. Qualquer outro `entityType` vira `EventoInvalidoException` e vai para a DLQ como `INVALIDO`, como na outra rota.
3. **Tradutor da API** (`TradutorApi<T>`): puro, sem acesso a banco. Monta a entidade canônica e uma `EscritaNegocio` (entidade, ação `INSERIR`/`ATUALIZAR`/`EXCLUIR`, `canonicalId`, colunas, chaves estrangeiras como UUID e, no cliente, as colunas do endereço).
4. **`AplicadorEscritaNegocio`**: chama o `EscritorNegocioJdbc`, que resolve as chaves e grava numa transação (seção 2). O resultado vai para o header `resultado` (`APLICADO` ou `OBSOLETO`).
5. **`CompletadorPgId`**: grava o `pgId` no nó (seção 4). Não roda para `RiskDecision`, que não tem nó próprio.
6. **`RegistradorProcessado`**: último passo; só um evento tratado sem erro entra em `processed_event`.

As `onException` do tratamento de falhas ([tratamento-falhas.md](tratamento-falhas.md)) valem para a nova rota: retry com *backoff*, DLQ em `integracao.dead_letter` e `spd.dlq` e reprocessamento. Nenhuma falha derruba a rota nem a escuta.

## 2. Regras de escrita

`EscritorNegocioJdbc` usa uma conexão própria (reaproveitada e revalidada, como os demais componentes JDBC do integrador) e aplica cada evento numa transação: `commit` quando o resultado é `APLICADO`, `rollback` em `OBSOLETO` e em qualquer erro.

| Situação | O que acontece |
|---|---|
| UUID sem linha em `id_mapping`, evento `*.created` | `INSERT ... RETURNING id` da linha de negócio e `INSERT` em `id_mapping` (`canonical_id`, `entity_type`, `pg_id`, `last_occurred_at` = `occurredAt`), na mesma transação. Cliente: insere `address` e depois `customer` com o `address_id`. |
| UUID sem mapeamento, `*.updated` | Exceção transitória (`EntidadeNaoSincronizadaException`): o `created` ainda não foi aplicado. Retry e, depois, DLQ `PENDENTE`. |
| UUID sem mapeamento, `*.deleted` | Nada a excluir: `OBSOLETO` (limitação descrita na regra 7 de [mapeamento-ids.md](mapeamento-ids.md)). |
| UUID mapeado, `created`/`updated` | `UPDATE` da linha do `pg_id`, só se `occurredAt` > `last_occurred_at`; o avanço de `last_occurred_at` vai na mesma transação. Cliente: atualiza também o `address` ligado, se o evento o traz. |
| UUID mapeado, `*.deleted` | `DELETE` da linha (cliente: `customer` e depois o `address` dele), com o mesmo controle de ordem. O mapeamento é mantido (regra 6). |
| Evento mais antigo que o último aplicado | `OBSOLETO`: nada muda; registrado em log (INFO). |
| Linha já excluída (mapeamento existe, linha não) | `OBSOLETO` no `updated`: não há o que atualizar. |
| `transaction.created` de UUID já mapeado | Duplicata lógica: `OBSOLETO`, sem reescrever. Não existe `transaction.updated`. |
| `account_device.linked` | Sem `id_mapping`. `INSERT ... ON CONFLICT (account_id, device_id) DO UPDATE` de `first_seen`/`last_seen`. |
| `account_device.unlinked` | `DELETE` da linha (`account_id`, `device_id`). |
| UUID já mapeado para outra entidade | Dado inválido: DLQ `INVALIDO`. |
| `transaction.decided` | Upsert em `risk_decision` e regravação de `risk_decision_rule`, ordenados por `evaluated_at` (seção 7). |

Colunas que o modelo canônico não tem ficam nulas: `transaction.card_id` e `transaction.merchant_id`. O dispositivo da transação é opcional (`device_id` nulo).

### Chaves estrangeiras e pai ausente

As chaves vêm como UUID (`customerId`, `originAccountId`, `destinationAccountId`, `deviceId`, `accountId`) e são convertidas em `pg_id` pelo `id_mapping` (regra 2). No PostgreSQL não existe linha "esboço": se o pai ainda não tem mapeamento, o escritor lança `EntidadeNaoSincronizadaException` e desfaz a transação. A exceção é **transitória**: a rota tenta de novo e, esgotadas as tentativas, o evento vai para a DLQ como `PENDENTE`. Quando o pai chega, o reprocessador reenvia o filho, que encontra o mapeamento.

### Violação de restrição

`document`, `account.number` e `device.fingerprint` são `UNIQUE`, e as chaves estrangeiras impedem, por exemplo, excluir um cliente que ainda tem contas. Quando o PostgreSQL recusa a escrita (SQLState da classe `23`), o escritor desfaz a transação e lança `RestricaoNegocioException`. Ela é marcada `SemRetry`: a rota não a repete (o resultado seria o mesmo) e o evento vai direto para a DLQ como `PENDENTE`, com 1 tentativa. O reprocessador ainda o tenta nos ciclos seguintes, porque o conflito pode ser desfeito por outra edição, e o marca `ABANDONADO` ao atingir o limite.

## 3. Ordem e idempotência

- **Duplicata exata** (mesmo `eventId`): descartada no início da rota (`DUPLICADO`).
- **Fora de ordem**: `last_occurred_at` do `id_mapping` (regra 7), compartilhado pelos dois sentidos. A decisão de risco é a exceção: é ordenada por `risk_decision.evaluated_at` (seção 7). Um `customer.updated` do desktop e um da API sobre o mesmo cliente são ordenados pelo `occurredAt`, que vem de relógios diferentes.
- **Reentrega** (retry ou reprocessamento de um evento já gravado): o UUID já está mapeado com `last_occurred_at` igual ao do evento, então o resultado é `OBSOLETO` e nada é gravado de novo.
- A `EscutaRedis` entrega os eventos numa única thread, na ordem em que chegam.

## 4. `pgId` no nó do Neo4j

A API grava o nó com o UUID que gerou, sem `pgId`. Depois do `commit` no PostgreSQL, o integrador grava `MATCH (n:<Rótulo> {id: $id}) SET n.pgId = $pgId` (rótulo `Customer`, `Account`, `Device` ou `Transaction`; `AccountDevice` é relacionamento e não tem `pgId`). O comando é idempotente e, com `MATCH`, não cria nó se a API já o excluiu.

Esse passo roda **também quando o resultado é `OBSOLETO`**, sempre que o `pg_id` é conhecido. Motivo: se o `SET` falhar depois do `commit` (Neo4j fora do ar), o evento vai para retry ou para a DLQ; na reentrega o UUID já está mapeado com o mesmo `last_occurred_at` e o resultado é `OBSOLETO`. Se o `SET` dependesse de `APLICADO`, o nó ficaria sem `pgId` para sempre. O retry do Camel repete só o passo que falhou, então a escrita no PostgreSQL não é refeita.

Depois disso, uma edição do mesmo cadastro no desktop chega com o `pgId`, o mapeamento devolve o mesmo UUID e o mesmo nó é atualizado.

## 5. Sem eco

O integrador grava no PostgreSQL direto por JDBC, sem passar pelo repositório do desktop, que é quem publica em `spd.pg.events`; e grava o `pgId` no Neo4j sem passar pela API, que é quem publica em `spd.neo.events`. Assim uma escrita do integrador nunca volta como evento (regra 8). O teste ponta a ponta confere que nada é publicado em `spd.pg.events` durante a sincronização.

## 6. Endereço do cliente

O endereço é um objeto de valor do cliente (`Address`: `street`, `number`, `city`, `state`, `zipCode`), sem UUID nem linha em `id_mapping`, ligado 1:1 pela coluna `customer.address_id`.

- **Eventos**: `customer.created` e `customer.updated`, dos dois lados, levam `payload.data.address` como objeto (`{"street": "...", "number": "...", "city": "...", "state": "GO", "zipCode": "..."}`). O desktop passou a publicá-lo (`ConversoresEvento.CLIENTE`); `customer.deleted` continua sem `data`.
- **API → PostgreSQL**: `address` é obrigatório em `customer.created` (`customer.address_id` é `NOT NULL`); em `customer.updated` é opcional e, se ausente, o endereço não muda.
- **Desktop → Neo4j**: o endereço vira as propriedades `addressStreet`, `addressNumber`, `addressCity`, `addressState` e `addressZipCode` do nó `Customer`, gravadas com `SET c += $endereco`. Se o evento não traz o endereço (eventos antigos, por exemplo), o mapa vai vazio e as propriedades que o nó já tem são mantidas.

## 7. Decisão de risco (`transaction.decided`)

O motor de regras avalia a transação e a API publica `transaction.decided` (`entityType` `RiskDecision`, `source` `api`). `payload.canonicalId` é o UUID da **transação** avaliada; `payload.data` traz `score`, `decision`, `evaluatedAt` e `rules` (exemplo em [esquema-eventos.md](esquema-eventos.md)). O tradutor é o `TradutorApiRiskDecision` e a entidade canônica, `canonico/RiskDecision`.

**Tradução** (pura, sem banco). Vira `INVALIDO`, sem retry: `source` diferente de `api`; `eventType` diferente de `transaction.decided`; `canonicalId` ausente ou que não é UUID; `score` ausente, não inteiro ou fora de 0–100; `decision` ausente ou fora de `APROVAR`/`REVISAR`/`BLOQUEAR`; `evaluatedAt` ausente ou inválido; `rules` que não é lista de códigos. `rules` ausente, nulo ou vazio significa nenhuma regra; códigos em branco são ignorados e os repetidos ficam uma vez só. A `EscritaNegocio` leva `score`, `decision` e `evaluated_at` como colunas, a transação como chave (`transaction_id` → `Transaction`) e os códigos no campo `regras`.

**Escrita** (`EscritorNegocioJdbc`, uma transação JDBC, com `rollback` total em qualquer erro):

1. Resolve o `pg_id` da transação pelo `id_mapping` (`entity_type` `Transaction`, UUID = `canonicalId`). Transação não mapeada lança `EntidadeNaoSincronizadaException`: retry e, esgotadas as tentativas, DLQ `PENDENTE`; o reprocessador aplica a decisão quando o `transaction.created` tiver chegado.
2. Upsert: `INSERT INTO risk_decision (transaction_id, score, decision, evaluated_at) ... ON CONFLICT (transaction_id) DO UPDATE SET ... WHERE risk_decision.evaluated_at < EXCLUDED.evaluated_at`. Se nenhuma linha foi inserida nem alterada, a decisão gravada é igual ou mais recente: `OBSOLETO`, nada muda (registrado em log, INFO).
3. Regras: `TEMPO_ESGOTADO` ([regras-risco.md](regras-risco.md), seção 4) não é regra do catálogo e é ignorado na ligação (log DEBUG); a decisão é gravada normalmente. Os demais códigos são procurados em `risk_rule.code` numa única consulta (`code = ANY (?)`). Qualquer código sem linha lança `RegraDesconhecidaException`, com a lista dos que faltam, e nada fica gravado. O integrador **não** cria linhas em `risk_rule` (`description` e `weight` são obrigatórios e não vêm no evento).
4. Apaga as ligações da transação em `risk_decision_rule` e insere as novas (uma por regra do catálogo).

A decisão não tem linha própria em `id_mapping` (a chave é o `transaction_id`) e não tem nó no Neo4j: o resultado não traz `pgId` e o `CompletadorPgId` não toca o grafo (a transação já recebeu o seu `pgId` no `transaction.created`). Nada é publicado de volta (sem eco).

**Por que `evaluated_at` e não `last_occurred_at`.** O `last_occurred_at` da linha `Transaction` do `id_mapping` guarda o `occurredAt` do `transaction.created` e controla a própria transação. Usá-lo também para a decisão misturaria os dois controles: uma decisão publicada com `occurredAt` igual ou anterior ao do `created` (nada impede a API de publicar os dois no mesmo instante) seria descartada sem nunca ter sido gravada. O `evaluatedAt` é o momento da avaliação, fica na própria linha de `risk_decision` e é comparado no mesmo comando do upsert, sem leitura separada. Com isso: mesmo `eventId` é `DUPLICADO` (`processed_event`); outro evento com o mesmo `evaluatedAt` ou mais antigo é `OBSOLETO`; um `evaluatedAt` mais recente sobrescreve a decisão e as regras.

**Falhas.**

| Situação | Resultado |
|---|---|
| Transação ainda não sincronizada | `EntidadeNaoSincronizadaException`: retry e DLQ `PENDENTE`; converge quando a transação chega. |
| Código fora do catálogo (exceto `TEMPO_ESGOTADO`) | `RegraDesconhecidaException`, marcada `SemRetry`: o catálogo não aparece sozinho em segundos, então vai direto para a DLQ como `PENDENTE` (1 tentativa). O reprocessador a aplica depois que a regra for cadastrada em `risk_rule`, ou a marca `ABANDONADO` ao atingir `INTEGRADOR_REPROCESSO_LIMITE`. |
| Chave estrangeira violada (mapeamento sem a linha de `transaction`) | `RestricaoNegocioException` (SemRetry), como nas demais entidades. |
| Dado inválido | DLQ `INVALIDO`. |

**Contrato com o desktop.** A fila de revisão do desktop lê `risk_decision` com `decision = REVISAR` e o analista troca `decision` para `APROVAR` ou `BLOQUEAR`, sem mudar `evaluated_at`. Se a API publicar depois uma **nova** avaliação da mesma transação (`evaluatedAt` mais recente), o upsert sobrescreve `score`, `decision`, `evaluated_at` e as regras, e a revisão do analista se perde no PostgreSQL: a regra aqui é "a avaliação mais recente vence". A reentrega da mesma avaliação (mesmo `evaluatedAt`) é `OBSOLETO` e não desfaz a revisão.

## 8. Limitações

- **A risk-api só publica `transaction.decided` em `spd.neo.events`**; os cadastros não são publicados. Os cadastros foram validados com eventos simulados no formato descrito acima (testes de rota e ponta a ponta com Testcontainers). Os nomes dos campos da API seguem os do desktop trocando `…PgId` por `…Id` (UUID); se a API passar a publicar cadastros com outros nomes, os tradutores `TradutorApi*` precisam acompanhar.
- **Ordem de `account_device`** não é controlada (não há `id_mapping`): um `linked` atrasado pode sobrescrever `first_seen`/`last_seen` ou recriar um vínculo removido.
- **`deleted` antes do `created`** da mesma entidade não tem o que excluir; o `created` atrasado cria a linha.
- **Decisão do analista pode ser sobrescrita.** Uma nova `transaction.decided` com `evaluatedAt` mais recente sobrescreve a `decision` revisada no desktop (seção 7). Evitar isso exigiria guardar a revisão à parte (por exemplo, uma coluna de revisão) ou não sobrescrever decisões já revisadas.
- **Catálogo de regras é pré-requisito.** O integrador não cria `risk_rule`. Decisões com código fora do catálogo ficam na DLQ como `PENDENTE` e, como toda falha não `INVALIDO` no reprocessamento, interrompem o ciclo em que aparecem até serem aplicadas ou virarem `ABANDONADO`.
- **`TEMPO_ESGOTADO` não fica registrado em `risk_decision_rule`.** Como não é regra do catálogo, só aparece no evento; no PostgreSQL a avaliação incompleta se reconhece apenas pela decisão (no mínimo `REVISAR`).
- **Violação de restrição** não é resolvida automaticamente: o evento fica na DLQ até alguém desfazer o conflito ou ele ser `ABANDONADO`.
- **Relógios diferentes**: o `occurredAt` do desktop e o da API não são comparáveis com precisão; edições quase simultâneas nos dois lados podem ser ordenadas errado.
