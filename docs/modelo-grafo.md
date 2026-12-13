# Modelo do grafo (Neo4j) e consultas Cypher

> Compatível com **Neo4j 5.9 ou superior** (a consulta de ciclos usa *quantified path patterns*).
> Os nomes e tipos seguem o [modelo canônico](modelo-canonico.md).

## 1. Convenções

- Todo nó tem `id` (UUID do **modelo canônico**) e `pgId` (chave primária no PostgreSQL). O mapeamento completo está em [mapeamento-ids.md](mapeamento-ids.md).
- **Nós criados pela API.** No contrato de cadastro pela API (que a `risk-api` não implementa), a API grava o nó completo, com o UUID que ela mesma gerou, mas **sem `pgId`** (o Neo4j não guarda propriedades nulas). O `pgId` é preenchido pelo integrador depois que a entidade é inserida no PostgreSQL (seção 6.5). Diferente de um nó "esboço", esse nó já tem todas as propriedades; só falta a chave do PostgreSQL.
- Nomes de rótulos em `PascalCase`, relacionamentos em `SNAKE_CASE`, propriedades em `camelCase`.
- Datas como `datetime` do Neo4j; valores monetários como `float`.
- **Nós "esboço".** Os eventos podem chegar fora de ordem (por exemplo, a transação antes da conta). Por isso as escritas usam `MERGE` também nos nós referenciados: se o nó ainda não existe, é criado só com o `id` e completado quando o evento da própria entidade chegar. Assim nenhum relacionamento se perde.

## 2. Nós

Propriedades do Neo4j não podem ser mapas, por isso o endereço do cliente fica em propriedades com prefixo `address` (`address.street` → `addressStreet`). O prefixo evita confusão com `Account.number`.

| Rótulo | Propriedade | Tipo | Observação |
|---|---|---|---|
| `Customer` | `id` | string (UUID) | único |
| | `pgId` | inteiro | ausente em nó criado pela API até a sincronização |
| | `name`, `document` | string | |
| | `createdAt` | datetime | |
| | `addressStreet`, `addressNumber`, `addressCity`, `addressState`, `addressZipCode` | string | endereço do cliente (objeto de valor `address` do modelo canônico) |
| `Account` | `id` | string (UUID) | único |
| | `pgId` | inteiro | ausente em nó criado pela API até a sincronização |
| | `number`, `status` | string | `status` ∈ {ATIVA, BLOQUEADA, ENCERRADA} |
| | `openedAt` | datetime | data real de abertura (vem do evento) |
| `Device` | `id` | string (UUID) | único |
| | `fingerprint` | string | único (restrição `device_fingerprint`); ausente no nó "esboço". A identificação é pelo `id` (seção 6.4) |
| | `pgId` | inteiro | ausente em nó criado pela API até a sincronização |
| | `os` | string | opcional |
| | `firstSeenAt` | datetime | |
| `Transaction` | `id` | string (UUID) | único |
| | `pgId` | inteiro | ausente em nó criado pela API até a sincronização |
| | `amount` | float | convertido do texto do modelo canônico com `toFloat` |
| | `currency`, `channel` | string | |
| | `timestamp` | datetime | |
| | `score` | inteiro 0–100 | preenchido pela avaliação |
| | `decision` | string | APROVAR, REVISAR ou BLOQUEAR |
| | `evaluatedAt` | datetime | preenchido pela avaliação |
| | `reviewedAt` | datetime | preenchido quando o analista aprova ou bloqueia na fila de revisão (`decision` passa a ser a do analista) |

## 3. Relacionamentos

| Relacionamento | Direção | Propriedades |
|---|---|---|
| `OWNS` | `(Customer)-[:OWNS]->(Account)` | — |
| `USES_DEVICE` | `(Account)-[:USES_DEVICE]->(Device)` | `firstSeen`, `lastSeen` |
| `SENT` | `(Account)-[:SENT]->(Transaction)` | — |
| `RECEIVED_BY` | `(Transaction)-[:RECEIVED_BY]->(Account)` | — |

Uma transferência da conta A para a conta B fica assim:

```
(A:Account)-[:SENT]->(t:Transaction)-[:RECEIVED_BY]->(B:Account)
```

Com a transação como nó, o resultado da avaliação (`score`, `decision`) fica guardado no próprio nó e cada transferência ocupa **dois saltos** nas consultas de ciclo.

### Diagrama

```mermaid
graph LR
    C[Customer] -- OWNS --> A1[Account]
    A1 -- USES_DEVICE --> D[Device]
    A2[Account] -- USES_DEVICE --> D
    A1 -- SENT --> T[Transaction]
    T -- RECEIVED_BY --> A2
```

## 4. Mapeamento com o modelo relacional

| PostgreSQL (JPA) | Neo4j |
|---|---|
| tabela `customer` | nó `Customer` |
| tabela `address` (FK `customer.address_id`, 1:1) | propriedades `address…` do nó `Customer` |
| tabela `account` (FK `customer_id`, 1:N) | nó `Account` + relacionamento `OWNS` |
| tabela `device` | nó `Device` |
| tabela associativa conta–dispositivo (N:M) | relacionamento `USES_DEVICE` |
| tabela `transaction` (FK origem e destino) | nó `Transaction` + `SENT` + `RECEIVED_BY` |


## 5. Restrições e índices

```cypher
CREATE CONSTRAINT customer_id IF NOT EXISTS FOR (n:Customer)    REQUIRE n.id IS UNIQUE;
CREATE CONSTRAINT account_id  IF NOT EXISTS FOR (n:Account)     REQUIRE n.id IS UNIQUE;
CREATE CONSTRAINT device_id   IF NOT EXISTS FOR (n:Device)      REQUIRE n.id IS UNIQUE;
CREATE CONSTRAINT tx_id       IF NOT EXISTS FOR (n:Transaction) REQUIRE n.id IS UNIQUE;

CREATE CONSTRAINT device_fingerprint IF NOT EXISTS FOR (n:Device) REQUIRE n.fingerprint IS UNIQUE;

CREATE INDEX tx_timestamp IF NOT EXISTS FOR (n:Transaction) ON (n.timestamp);
CREATE INDEX account_pgid IF NOT EXISTS FOR (n:Account)     ON (n.pgId);
```

As restrições de unicidade em `id` é que permitem ao integrador usar `MERGE` de forma **idempotente**.

## 6. Escrita idempotente (usada pelo integrador)

Todas as escritas podem ser repetidas ou chegar fora de ordem sem duplicar nem perder dados.

### 6.1 Cliente

```cypher
// Parâmetros: $id, $pgId, $name, $document, $createdAt,
//             $street, $number, $city, $state, $zipCode
MERGE (c:Customer {id: $id})
SET c.pgId = $pgId,
    c.name = $name,
    c.document = $document,
    c.createdAt = datetime($createdAt),
    c.addressStreet = $street,
    c.addressNumber = $number,
    c.addressCity = $city,
    c.addressState = $state,
    c.addressZipCode = $zipCode;
```

### 6.2 Conta

```cypher
// Parâmetros: $id, $pgId, $number, $status, $openedAt, $customerId
MERGE (a:Account {id: $id})
SET a.pgId = $pgId,
    a.number = $number,
    a.status = $status,
    a.openedAt = datetime($openedAt)
WITH a
// se o titular mudou, remove o vínculo antigo
OPTIONAL MATCH (oc:Customer)-[old:OWNS]->(a)
  WHERE oc.id <> $customerId
DELETE old
WITH DISTINCT a
// cria o cliente "esboço" se o evento dele ainda não chegou
MERGE (c:Customer {id: $customerId})
MERGE (c)-[:OWNS]->(a);
```

### 6.3 Transação

```cypher
// Parâmetros: $id, $pgId, $amount, $currency, $timestamp, $channel, $originId, $destId
MERGE (t:Transaction {id: $id})
SET t.pgId = $pgId,
    t.amount = toFloat($amount),
    t.currency = $currency,
    t.timestamp = datetime($timestamp),
    t.channel = $channel
WITH t
// contas "esboço" se os eventos delas ainda não chegaram
MERGE (o:Account {id: $originId})
MERGE (d:Account {id: $destId})
MERGE (o)-[:SENT]->(t)
MERGE (t)-[:RECEIVED_BY]->(d);
```

### 6.4 Dispositivo e uso de dispositivo

Como os demais nós, o dispositivo é identificado pelo `id` (`MERGE` por `id`). Um `account_device.linked` pode chegar antes do `device.created`. Nesse caso, o vínculo cria o dispositivo "esboço" só com o `id`, e o `device.created` completa esse mesmo nó. Um `MERGE` por `fingerprint` não encontraria o esboço (que ainda não tem `fingerprint`) e criaria um segundo nó com o mesmo `id`, violando a restrição `device_id`.

O `fingerprint` mantém a restrição de unicidade (seção 5). Como o desktop declara `fingerprint` `UNIQUE` no PostgreSQL, um fingerprint corresponde a um único `pgId` e, pelo mapeamento de IDs ([mapeamento-ids.md](mapeamento-ids.md)), a um único UUID.

Dispositivo (`device.created` e `device.updated`):

```cypher
// Parâmetros: $id, $pgId, $fingerprint, $os, $firstSeenAt
MERGE (dv:Device {id: $id})
SET dv.pgId = $pgId,
    dv.fingerprint = $fingerprint,
    dv.os = $os,
    dv.firstSeenAt = datetime($firstSeenAt);
```

Uso do dispositivo pela conta (`account_device.linked`); conta e dispositivo que ainda não chegaram viram nós "esboço", e `firstSeen` só é gravado na criação do relacionamento:

```cypher
// Parâmetros: $accountId, $deviceId, $firstSeen, $lastSeen
MERGE (a:Account {id: $accountId})
MERGE (dv:Device {id: $deviceId})
MERGE (a)-[u:USES_DEVICE]->(dv)
  ON CREATE SET u.firstSeen = datetime($firstSeen)
SET u.lastSeen = datetime($lastSeen);
```

Fim do uso (`account_device.unlinked`):

```cypher
// Parâmetros: $accountId, $deviceId
MATCH (:Account {id: $accountId})-[u:USES_DEVICE]->(:Device {id: $deviceId})
DELETE u;
```

`device.deleted` remove o nó e seus relacionamentos (`MATCH (n:Device {id: $id}) DETACH DELETE n`), mantendo o mapeamento (regra 6 de [mapeamento-ids.md](mapeamento-ids.md)). Os comandos de um evento rodam numa única transação do Neo4j.

### 6.5 `pgId` de nós criados pela API

Depois de inserir no PostgreSQL uma entidade criada pela API ([mapeamento-ids.md](mapeamento-ids.md), regra 4), o integrador completa o nó com o `pgId`. O rótulo vem do `entityType` do evento:

```cypher
// Parâmetros: $id, $pgId (rótulo: Customer, Account, Device ou Transaction)
MATCH (n:Customer {id: $id})
SET n.pgId = $pgId;
```

A escrita usa `MATCH`: se o nó já foi excluído pela API, não há o que completar. Repetir o comando não muda o resultado, e ele não passa pela API, então não gera evento em `spd.neo.events` (regra 8, "sem eco").

## 7. Consultas de investigação

### 7.1 Dispositivos compartilhados

Dispositivos usados por duas ou mais contas (`$minContas`, padrão 2):

```cypher
MATCH (d:Device)<-[:USES_DEVICE]-(a:Account)
WITH d, collect(DISTINCT a) AS contas
WHERE size(contas) >= $minContas
RETURN d.id          AS dispositivo,
       d.fingerprint AS fingerprint,   // nulo enquanto o dispositivo for "esboço"
       size(contas)  AS qtdContas,
       [c IN contas | c.id] AS contas
ORDER BY qtdContas DESC;
```

Contas ligadas a um dispositivo suspeito, com seus titulares (pelo `fingerprint`, que é único; para um dispositivo ainda "esboço", use `{id: $deviceId}`):

```cypher
MATCH (d:Device {fingerprint: $fingerprint})<-[:USES_DEVICE]-(a:Account)
OPTIONAL MATCH (c:Customer)-[:OWNS]->(a)
RETURN a.id AS conta, a.number AS numero, c.name AS titular;
```

### 7.2 Ciclos de transferência

Dinheiro que sai de uma conta e volta para ela passando por 3 a 5 contas, com todas as transações a partir de `$desde` (um `datetime`). O filtro de data é aplicado durante a travessia, e cada ciclo aparece **uma única vez**: só é retornado a partir da conta de menor `id`.

```cypher
MATCH (a:Account)
      ( (:Account)-[:SENT]->(t:Transaction WHERE t.timestamp >= $desde)-[:RECEIVED_BY]->(y:Account) ){3,5}
      (a)
WHERE all(n IN y WHERE a.id <= n.id)
  AND size(y) = size(reduce(s = [], n IN y |
                            CASE WHEN n IN s THEN s ELSE s + n END))
RETURN [a.id] + [n IN y | n.id] AS ciclo,
       size(t)                  AS qtdTransferencias,
       reduce(total = 0.0, tx IN t | total + tx.amount) AS valorTotal
ORDER BY valorTotal DESC
LIMIT 50;
```

- `t` e `y` são listas (uma posição por transferência do ciclo); `y` termina na própria conta `a`.
- O primeiro `WHERE` mantém só a rotação que começa na conta de menor `id`.
- O `reduce` descarta caminhos que repetem uma conta no meio do ciclo, mantendo só ciclos simples.

### 7.3 Redes de contas-laranja

Contas que recebem de **muitas origens distintas** e repassam quase tudo. Parâmetros sugeridos: `$desde` (data inicial), `$minOrigens` = 5, `$razaoRepasse` = 0.8:

```cypher
MATCH (a:Account)
OPTIONAL MATCH (o:Account)-[:SENT]->(tin:Transaction)-[:RECEIVED_BY]->(a)
  WHERE tin.timestamp >= $desde AND o <> a
WITH a, count(DISTINCT o) AS qtdOrigens,
        coalesce(sum(tin.amount), 0.0) AS totalEntrada
WHERE qtdOrigens >= $minOrigens
OPTIONAL MATCH (a)-[:SENT]->(tout:Transaction)
  WHERE tout.timestamp >= $desde
WITH a, qtdOrigens, totalEntrada, coalesce(sum(tout.amount), 0.0) AS totalSaida
WHERE totalEntrada > 0 AND totalSaida / totalEntrada >= $razaoRepasse
RETURN a.id AS conta, qtdOrigens, totalEntrada, totalSaida,
       totalSaida / totalEntrada AS razaoRepasse
ORDER BY qtdOrigens DESC;
```

Rede ao redor de uma conta suspeita (transferências e dispositivos em comum):

```cypher
MATCH (a:Account {id: $contaId})
OPTIONAL MATCH p1 = (a)-[:SENT|RECEIVED_BY*1..4]-(:Account)
OPTIONAL MATCH p2 = (a)-[:USES_DEVICE]->(:Device)<-[:USES_DEVICE]-(:Account)
RETURN a, p1, p2;
```

### 7.4 Consultas de apoio ao motor de risco

Estas consultas são usadas pelo `risk-engine`. As janelas são calculadas **a partir do momento da transação avaliada** (`$ate`), e não do relógio atual, para dar o mesmo resultado em reprocessamentos e no simulador.

**Velocidade:** transações enviadas pela conta na janela, sem contar a própria transação avaliada. Parâmetros: `$contaId`, `$desde`, `$ate` (normalmente `$ate` = momento da transação e `$desde` = `$ate` menos a janela do catálogo de regras) e `$txId`.

```cypher
MATCH (:Account {id: $contaId})-[:SENT]->(t:Transaction)
WHERE t.timestamp >= $desde AND t.timestamp < $ate AND t.id <> $txId
RETURN count(t) AS qtd, coalesce(sum(t.amount), 0.0) AS total;
```

**Dispositivo compartilhado:** quantas outras contas usam o dispositivo **da transação avaliada** (`$deviceId`). A consulta parte do dispositivo, e não da conta de origem, para contar as outras contas também quando a origem ainda não tem `USES_DEVICE` com ele (dispositivo novo):

```cypher
MATCH (d:Device {id: $deviceId})<-[:USES_DEVICE]-(o:Account)
WHERE o.id <> $contaId
RETURN count(DISTINCT o) AS outrasContas;
```

**Gravar o resultado da avaliação:** a escrita usa `MATCH`, e não `MERGE`: só grava em uma transação que já existe no grafo (sincronizada pelo integrador). Assim uma avaliação de transação desconhecida não cria um nó solto que o integrador nunca completaria; nesse caso a consulta não devolve linhas.

```cypher
MATCH (t:Transaction {id: $txId})
SET t.score = $score,
    t.decision = $decision,
    t.evaluatedAt = datetime()
RETURN t.id AS id, t.decision AS decision;
```
