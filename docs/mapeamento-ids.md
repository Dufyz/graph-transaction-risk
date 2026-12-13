# Mapeamento de IDs

PostgreSQL usa chaves numéricas (`pgId`) e o modelo canônico usa UUID ([modelo-canonico.md](modelo-canonico.md)). O integrador mantém uma tabela de correspondência entre os dois e a usa nos dois sentidos da sincronização (desktop → Neo4j e API → PostgreSQL). O Neo4j **não usa o ID interno dele**: guarda o UUID em `id` e o ID do PostgreSQL em `pgId`.

## Origem do UUID

Quem cria a entidade gera o UUID dela:

- **Entidade criada no desktop.** O desktop só conhece o `pgId`. O integrador gera o UUID na primeira vez que vê a entidade (regra 1) e grava o nó já com `pgId`.
- **Entidade criada na API.** A API gera o UUID, grava o nó com `pgId` nulo e publica o evento com o UUID em `payload.canonicalId`. O integrador cria a linha no PostgreSQL, registra o par em `id_mapping` e só então grava o `pgId` no nó (regra 4).

Depois disso a entidade tem um único UUID, seja qual for o lado que a altere: editar no desktop um cadastro criado pela API resolve o `pgId` para o mesmo UUID e atualiza o mesmo nó.

## Tabelas do integrador

Ficam no schema `integracao` do PostgreSQL:

```sql
CREATE SCHEMA IF NOT EXISTS integracao;

CREATE TABLE integracao.id_mapping (
  canonical_id UUID        PRIMARY KEY,
  entity_type  VARCHAR(30) NOT NULL,
  pg_id        BIGINT      NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_occurred_at TIMESTAMPTZ,
  UNIQUE (entity_type, pg_id)
);

CREATE TABLE integracao.processed_event (
  event_id     UUID        PRIMARY KEY,
  processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

- `id_mapping` liga cada entidade (`entity_type` + `pg_id`) ao seu UUID canônico. `last_occurred_at` guarda o `occurredAt` do último evento aplicado à entidade (nulo enquanto nenhum foi aplicado). Como `pg_id` é obrigatório, uma entidade criada pela API só ganha linha aqui quando o integrador a insere no PostgreSQL (regra 4).
- `processed_event` guarda os eventos já tratados, para garantir idempotência ([esquema-eventos.md](esquema-eventos.md)). O receptor idempotente segue esta ordem:
  1. **Verifica na entrada.** Depois de validar o envelope e antes da tradução, o integrador consulta o `eventId` em `processed_event`. Se ele já estiver lá, o evento é descartado como duplicado (registrado em log), sem tradução nem escrita no destino.
  2. **Registra depois da escrita.** O `eventId` só é gravado (`INSERT ... ON CONFLICT DO NOTHING`) depois que a escrita no destino terminou sem erro. Evento descartado por ser mais antigo que o último aplicado (regra 7) também conta como tratado e é registrado.
  3. **Falha não registra.** Evento inválido ou que falha na tradução ou na escrita (por exemplo, Neo4j ou PostgreSQL fora do ar, ou pai ainda não sincronizado no PostgreSQL, regra 3) não é registrado, para poder ser reprocessado pelo *retry*.

  A mesma ordem vale para `spd.pg.events` e `spd.neo.events`.
- `AccountDevice` não tem ID próprio: é identificada por (`accountId`, `deviceId`) e fica fora do `id_mapping`.
- O endereço do cliente também fica fora do `id_mapping`: é um objeto de valor do `Customer` ([modelo-canonico.md](modelo-canonico.md)), ligado 1:1 à linha de `customer` pela chave `address_id`.

## Regras

1. **PostgreSQL → Neo4j.** O integrador consulta `(entity_type, pg_id)`. Se não existir, gera um UUID e insere em `id_mapping`. Depois grava o nó no Neo4j com `id` = UUID e `pgId` = ID do PostgreSQL.
2. **Chaves estrangeiras.**
   - *Desktop → Neo4j:* campos como `customerPgId`, `originAccountPgId` ou `devicePgId` (→ `deviceId`) são convertidos para UUID pelo mesmo mapeamento antes de montar a entidade canônica.
   - *API → PostgreSQL:* campos como `customerId`, `originAccountId` ou `deviceId` são convertidos para `pg_id` pelo mapeamento antes de montar o `INSERT`/`UPDATE`.
   - O dispositivo é opcional em `transaction.created` nos dois sentidos: se vier ausente, fica ausente no destino (`device_id` nulo no PostgreSQL), sem erro.
3. **Pai ainda não mapeado.** O tratamento depende do sentido, porque só o Neo4j aceita um registro incompleto do pai.
   - *Desktop → Neo4j:* se o evento referencia uma entidade pai que ainda não tem mapeamento (por exemplo, `account.created` antes de `customer.created`, ou `account_device.linked` antes de `device.created`), o integrador **não** manda o evento para *retry* nem para `spd.dlq`: resolve a chave estrangeira pela regra 2 (gera o UUID do pai e o registra em `id_mapping`) e cria no Neo4j um nó "esboço" do pai, só com o `id` ([modelo-grafo.md](modelo-grafo.md)). Quando o evento do pai chega, o `MERGE` por `id` completa as propriedades do mesmo nó, e o UUID é o mesmo, pois já está no mapeamento.
   - *API → PostgreSQL:* no PostgreSQL não existe linha "esboço" (as chaves estrangeiras e os campos `NOT NULL` impedem). Se o UUID do pai ainda não está em `id_mapping` (o evento do pai ainda não foi aplicado), a tradução lança uma exceção: o evento não é registrado e segue para *retry* e, se as tentativas se esgotarem, para `spd.dlq`. Quando o pai é sincronizado, o *retry* do filho encontra o mapeamento.
   - Fora esse caso, *retry* e `spd.dlq` ficam para falhas de infraestrutura (Neo4j ou PostgreSQL indisponível) e para eventos inválidos.
4. **API → PostgreSQL.** Eventos da API trazem o UUID em `payload.canonicalId`. O integrador consulta o UUID em `id_mapping`:
   - **UUID não mapeado** (entidade criada pela API): insere a linha de negócio com `INSERT ... RETURNING id` e o par (UUID, `pg_id`) em `id_mapping`, com `last_occurred_at` = `occurredAt`, numa única transação. Para cliente, insere primeiro a linha de `address` e depois a de `customer`, que aponta para ela.
   - **UUID já mapeado:** aplica `UPDATE` ou `DELETE` na linha de `pg_id` correspondente (cliente: atualiza também a linha de `address` ligada a ele; exclusão de cliente remove as duas).
   - **`pgId` no nó:** depois do *commit* no PostgreSQL, o integrador grava `SET n.pgId = $pgId` no nó do UUID. Esse `SET` é idempotente e é feito sempre que o mapeamento existe, inclusive quando o evento é descartado pela regra 7, para que um reprocessamento depois de uma falha nessa etapa ainda complete o `pgId`.
   - **`transaction.decided`:** resolve o `pg_id` da transação e grava a decisão de risco nela, pela mesma rota. A decisão não tem linha própria em `id_mapping` e não usa `last_occurred_at`: a ordem é dada por `risk_decision.evaluated_at` ([sincronizacao-api-postgres.md](sincronizacao-api-postgres.md), seção 6.7).
5. **Atomicidade.** A inserção em `id_mapping` e a escrita no destino devem ser tratadas como uma unidade. No sentido desktop → Neo4j, se a escrita no destino falhar, o evento é refeito sem criar um segundo UUID, graças à restrição `UNIQUE (entity_type, pg_id)`. No sentido API → PostgreSQL, a linha de negócio e a de `id_mapping` ficam na mesma transação JDBC: ou as duas existem, ou nenhuma, e o reprocessamento não duplica a linha (a chave é o UUID).
6. **Exclusão.** Ao excluir uma entidade, o mapeamento é mantido, para o UUID não ser reaproveitado e eventos atrasados não ressuscitarem o registro.
7. **Ordem dos eventos.** Vale nos dois sentidos. Ao aplicar um evento `created` ou `updated`, o integrador só grava no destino se o `occurredAt` do evento for maior que `last_occurred_at` (ou se este for nulo). A atualização de `last_occurred_at` acontece na mesma transação da escrita no destino, por exemplo `UPDATE integracao.id_mapping SET last_occurred_at = ? WHERE canonical_id = ? AND (last_occurred_at IS NULL OR last_occurred_at < ?)`; se nenhuma linha for alterada, o evento é mais antigo que o último aplicado e é descartado (e registrado em log). Como o mapeamento é mantido após a exclusão (regra 6), `last_occurred_at` também impede que um `updated` atrasado ressuscite um registro excluído.

   Limitações conhecidas:
   - `AccountDevice` não tem linha em `id_mapping`, então a ordem de `account_device.linked`/`unlinked` não é controlada: um evento atrasado pode sobrescrever `firstSeen`/`lastSeen` com valores antigos ou recriar um vínculo já removido.
   - No sentido API → PostgreSQL, um `*.deleted` que chega antes do `created` da mesma entidade não encontra mapeamento e não tem o que excluir; o `created` atrasado cria a linha mesmo assim.
   - O `occurredAt` do desktop e o da API vêm de relógios diferentes; edições quase simultâneas da mesma entidade nos dois lados podem ser ordenadas errado.
8. **Sem eco.** Nenhuma escrita do integrador gera evento de volta. No PostgreSQL ele grava por JDBC, sem passar pelo repositório JPA do desktop (que é quem publica em `spd.pg.events`); no Neo4j ele grava direto, sem passar pela API (que é quem publica em `spd.neo.events`). Assim uma entidade criada pela API chega ao PostgreSQL e não volta ao Neo4j como evento do desktop, e vice-versa. Só uma edição feita depois, por uma pessoa no desktop ou por um cliente da API, gera um evento novo.

## Exemplo

| `entity_type` | `pg_id` | `canonical_id` |
|---|---|---|
| `Account` | 42 | `3f2504e0-4f89-41d3-9a0c-0305e82c3301` |

No Neo4j:

```cypher
(:Account {id: "3f2504e0-4f89-41d3-9a0c-0305e82c3301", pgId: 42})
```

Cliente criado pela API (exemplo de `customer.created` em [esquema-eventos.md](esquema-eventos.md)). Logo depois da gravação pela API, antes da sincronização:

```cypher
(:Customer {id: "6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0", name: "Maria Souza", ...})   // sem pgId
```

O Neo4j não guarda propriedades nulas: "`pgId` nulo" quer dizer que o nó ainda não tem a propriedade.

Depois que o integrador insere o cliente no PostgreSQL (`pg_id` = 15, por exemplo):

| `entity_type` | `pg_id` | `canonical_id` |
|---|---|---|
| `Customer` | 15 | `6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0` |

```cypher
(:Customer {id: "6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0", pgId: 15, name: "Maria Souza", ...})
```

Se o cliente for editado depois no desktop, o evento traz `pgId` = 15, o integrador encontra o mesmo UUID e atualiza o mesmo nó.
