# Esquema dos eventos

Eventos em JSON, publicados em Redis Pub/Sub e consumidos pelo integrador (Lettuce + Camel). Os campos seguem o [modelo canônico](modelo-canonico.md) e os IDs seguem o [mapeamento de IDs](mapeamento-ids.md).

## Canais

| Canal | Quem publica | Quem consome |
|---|---|---|
| `spd.pg.events` | Desktop (repositório JPA) | Integrador |
| `spd.neo.events` | API (cadastros e decisões de risco) | Integrador |
| `spd.dlq` | Integrador (falhas) | Operação/análise manual |

## Envelope

Todo evento tem os campos abaixo.

| Campo | Tipo | Descrição |
|---|---|---|
| `eventId` | UUID | Identificador único; chave de idempotência |
| `eventType` | texto | Tipo do evento (tabela abaixo) |
| `entityType` | texto | `Customer`, `Account`, `Device`, `AccountDevice`, `Transaction` ou `RiskDecision` |
| `schemaVersion` | inteiro | Versão do esquema (hoje `1`) |
| `occurredAt` | data/hora | Quando ocorreu; permite descartar `updated` fora de ordem |
| `source` | texto | `desktop` ou `api` |
| `correlationId` | UUID | Liga eventos do mesmo fluxo (ex.: criação e decisão da mesma transação) |
| `payload` | objeto | Conteúdo, descrito abaixo |

### Payload

- **Desktop** (`source = desktop`): `payload.pgId` com o ID do PostgreSQL e `payload.data` com os campos da entidade, em que as chaves estrangeiras vêm como `…PgId`.
- **API** (`source = api`): `payload.canonicalId` com o UUID e `payload.data` com os campos, em que as chaves estrangeiras vêm como UUID, com os nomes do [modelo canônico](modelo-canonico.md) (`customerId`, `accountId`, `deviceId`, `originAccountId`, `destinationAccountId`). O UUID é gerado pela própria API ao criar a entidade ([mapeamento-ids.md](mapeamento-ids.md)).
- Os campos de `payload.data` têm os mesmos nomes e formatos nos dois sentidos; só as chaves estrangeiras mudam (`…PgId` no desktop, `…Id` na API). Datas em ISO-8601 UTC e `amount` como decimal em texto (ex.: `"5200.00"`).
- `AccountDevice` não tem ID próprio: em `account_device.*` não há `pgId` nem `canonicalId`, e a chave vai em `data` (`accountPgId` + `devicePgId` no desktop, `accountId` + `deviceId` na API).
- Eventos de exclusão (`*.deleted`, `account_device.unlinked`) não precisam de `data` completo, só do identificador.
- Em `transaction.created`, `payload.data` traz a conta de origem, a de destino e, opcionalmente, o dispositivo usado (omitido quando a transação não tem dispositivo): `originAccountPgId`, `destinationAccountPgId` e `devicePgId` no desktop, que o integrador converte em UUID ([mapeamento-ids.md](mapeamento-ids.md)); `originAccountId`, `destinationAccountId` e `deviceId` na API.

### Endereço do cliente

Em `customer.created` e `customer.updated`, dos dois lados, `payload.data.address` traz o endereço como objeto, com todos os campos obrigatórios:

| Campo | Tipo | Descrição |
|---|---|---|
| `street` | texto | Logradouro |
| `number` | texto | Número (até 20 caracteres) |
| `city` | texto | Cidade |
| `state` | texto (2 letras) | UF |
| `zipCode` | texto | CEP (até 9 caracteres) |

O endereço é um objeto de valor do cliente ([modelo-canonico.md](modelo-canonico.md)): não tem identificador próprio no evento. O ID da linha de `address` no PostgreSQL não é publicado.

## Tipos de evento

### Desktop → Neo4j (`spd.pg.events`)

| `eventType` | Efeito no Neo4j |
|---|---|
| `customer.created` / `updated` / `deleted` | `MERGE` (com as propriedades de endereço) ou `DETACH DELETE` em `Customer` |
| `account.created` / `updated` / `deleted` | `Account` + `OWNS` |
| `device.created` / `updated` | `Device` |
| `account_device.linked` / `unlinked` | cria ou remove `USES_DEVICE` |
| `transaction.created` | `Transaction` + `SENT` + `RECEIVED_BY` |
| `transaction.reviewed` | grava a decisão do analista (`decision`, `reviewedAt`) no nó `Transaction` |

`transaction.reviewed` é publicado pela fila de revisão do desktop quando o analista aprova ou bloqueia uma transação com decisão `REVISAR`. O `entityType` é `RiskDecision` e `payload.pgId` é o ID da transação no PostgreSQL (a chave de `risk_decision` é a própria transação). Em `payload.data` vão `decision` (`APROVAR` ou `BLOQUEAR`) e `reviewedAt` (ISO-8601 UTC). O integrador usa o mesmo UUID da transação e não aplica o controle de ordem da regra 7: uma revisão que chega antes do `transaction.created` não descarta a criação. Revisões fora de ordem da mesma transação são resolvidas pelo `reviewedAt`.

### API → PostgreSQL (`spd.neo.events`)

A `risk-api` publica apenas `transaction.decided`; os eventos de cadastro deste canal fazem parte do contrato aceito pelo integrador. Quem publica grava primeiro no Neo4j e depois publica o evento; o integrador leva a mudança ao PostgreSQL por JDBC ([mapeamento-ids.md](mapeamento-ids.md), regra 4).

| `eventType` | Efeito no PostgreSQL |
|---|---|
| `customer.created` / `updated` / `deleted` | `INSERT`/`UPDATE`/`DELETE` em `address` e `customer` |
| `account.created` / `updated` / `deleted` | `INSERT`/`UPDATE`/`DELETE` em `account` |
| `device.created` / `updated` / `deleted` | `INSERT`/`UPDATE`/`DELETE` em `device` |
| `account_device.linked` / `unlinked` | insere/atualiza ou remove a linha da tabela associativa |
| `transaction.created` | `INSERT` em `transaction` (transações não são alteradas nem removidas) |
| `transaction.decided` | grava a decisão de risco da transação |

`device.deleted` só existe do lado da API: o desktop não exclui dispositivos.

## Exemplos

Evento do desktop:

```json
{
  "eventId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "eventType": "account.created",
  "entityType": "Account",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T14:03:22Z",
  "source": "desktop",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000001",
  "payload": {
    "pgId": 42,
    "data": {
      "customerPgId": 7,
      "number": "0001-23456-7",
      "status": "ATIVA",
      "openedAt": "2026-11-27T14:03:00Z"
    }
  }
}
```

Evento do desktop para uma transação:

```json
{
  "eventId": "5d1c6e2a-8b3f-4c7d-9e0a-1f2b3c4d5e6f",
  "eventType": "transaction.created",
  "entityType": "Transaction",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T14:05:00Z",
  "source": "desktop",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000002",
  "payload": {
    "pgId": 1001,
    "data": {
      "originAccountPgId": 42,
      "destinationAccountPgId": 57,
      "devicePgId": 13,
      "amount": "5200.00",
      "currency": "BRL",
      "timestamp": "2026-11-27T14:04:58Z",
      "channel": "app"
    }
  }
}
```

Evento da API para um cliente novo (o mesmo `address` vai em `customer.*` do desktop):

```json
{
  "eventId": "2c4e6a8b-1d3f-4a5c-8e7b-9f0a1b2c3d4e",
  "eventType": "customer.created",
  "entityType": "Customer",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T15:10:00Z",
  "source": "api",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000003",
  "payload": {
    "canonicalId": "6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0",
    "data": {
      "name": "Maria Souza",
      "document": "12345678901",
      "createdAt": "2026-11-27T15:10:00Z",
      "address": {
        "street": "Rua 10",
        "number": "250",
        "city": "Goiânia",
        "state": "GO",
        "zipCode": "74000-000"
      }
    }
  }
}
```

Evento da API para uma transação nova, com as chaves estrangeiras em UUID:

```json
{
  "eventId": "8a7b6c5d-4e3f-4a1b-9c0d-e1f2a3b4c5d6",
  "eventType": "transaction.created",
  "entityType": "Transaction",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T15:12:00Z",
  "source": "api",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000004",
  "payload": {
    "canonicalId": "1e2d3c4b-5a69-4788-9a0b-c1d2e3f4a5b6",
    "data": {
      "originAccountId": "3f2504e0-4f89-41d3-9a0c-0305e82c3301",
      "destinationAccountId": "a8098c1a-f86e-41d0-8c40-d3f1e2b4c5a6",
      "deviceId": "c9bf9e57-1685-4c89-bafb-ff5af830be8a",
      "amount": "5200.00",
      "currency": "BRL",
      "timestamp": "2026-11-27T15:11:58Z",
      "channel": "app"
    }
  }
}
```

Evento do desktop com a decisão do analista:

```json
{
  "eventId": "3b9d2f1a-7c4e-4f8a-b6d5-0e1f2a3b4c5d",
  "eventType": "transaction.reviewed",
  "entityType": "RiskDecision",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T16:20:00Z",
  "source": "desktop",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000005",
  "payload": {
    "pgId": 1001,
    "data": {
      "decision": "BLOQUEAR",
      "reviewedAt": "2026-11-27T16:20:00Z"
    }
  }
}
```

Evento da API com a decisão de risco:

```json
{
  "eventId": "0f8fad5b-d9cb-469f-a165-70867728950e",
  "eventType": "transaction.decided",
  "entityType": "RiskDecision",
  "schemaVersion": 1,
  "occurredAt": "2026-11-27T14:05:01Z",
  "source": "api",
  "correlationId": "b1a2c3d4-0000-4000-8000-000000000002",
  "payload": {
    "canonicalId": "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33",
    "data": {
      "score": 70,
      "decision": "BLOQUEAR",
      "evaluatedAt": "2026-11-27T14:05:01Z",
      "rules": ["VALOR_ALTO", "CICLO"]
    }
  }
}
```

Aqui `canonicalId` é o UUID da transação avaliada.

## Garantias e limitações

- **Idempotência.** O integrador grava o `eventId` em `processed_event`; evento repetido é descartado sem alterar o resultado. A consulta é feita logo após a validação do envelope e o registro só depois da escrita com sucesso (inclusive de evento descartado por ser antigo); evento com falha não é registrado. Vale para os dois canais de entrada (`spd.pg.events` e `spd.neo.events`). A ordem completa está em [mapeamento-ids.md](mapeamento-ids.md).
- **Ordem.** O Redis Pub/Sub não garante ordem entre publicadores. Para `created` e `updated`, nos dois sentidos, o integrador ignora eventos com `occurredAt` anterior ao último aplicado, guardado em `integracao.id_mapping.last_occurred_at` (regra 7 de [mapeamento-ids.md](mapeamento-ids.md)). A ordem de `account_device.linked`/`unlinked` não é controlada (limitação descrita na mesma regra). O `occurredAt` do desktop e o da API vêm de relógios diferentes; edições quase simultâneas da mesma entidade nos dois lados podem ser ordenadas errado.
- **Sem eco.** O integrador grava no PostgreSQL por JDBC, sem passar pelo desktop, e grava o `pgId` no Neo4j sem passar pela API. Por isso uma escrita do integrador nunca gera evento de volta em `spd.pg.events` ou `spd.neo.events` (regra 8 de [mapeamento-ids.md](mapeamento-ids.md)).
- **Perda de mensagens.** Redis Pub/Sub não armazena mensagens: se o integrador estiver fora do ar, os eventos publicados nesse período se perdem. É uma limitação conhecida da abordagem pedida no tutorial. Uma mitigação possível é uma tabela *outbox* no PostgreSQL, com reenvio dos eventos pendentes.
- **Falhas.** Evento inválido ou que esgota as tentativas de *retry* vai para a dead-letter (`integracao.dead_letter` e `spd.dlq`), com o erro e o evento original, e é reprocessado quando a falha é transitória. Detalhes em [tratamento-falhas.md](tratamento-falhas.md).
- **Evolução.** Mudanças incompatíveis incrementam `schemaVersion`; o integrador rejeita versões que não conhece.
