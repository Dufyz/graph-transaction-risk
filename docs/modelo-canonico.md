# Modelo canônico de dados

O modelo canônico é a representação neutra das entidades do sistema, independente de PostgreSQL (JPA) e de Neo4j. O integrador traduz **PostgreSQL → canônico → Neo4j** (cadastros feitos no desktop) e **Neo4j → canônico → PostgreSQL** (cadastros feitos pela API e decisões de risco), de modo que nenhum dos dois bancos precise conhecer o outro.

## Convenções

- **IDs:** UUID (v4), gerados por quem cria a entidade: pelo integrador, na primeira vez que vê uma entidade criada no desktop, ou pela própria API, ao criar a entidade. A relação com o ID do PostgreSQL está em [mapeamento-ids.md](mapeamento-ids.md).
- **Datas:** ISO-8601 em UTC (ex.: `2026-11-27T14:03:22Z`).
- **Dinheiro:** `amount` como decimal em texto (ex.: `"1500.00"`) para não perder precisão, mais `currency` em ISO-4217 (ex.: `BRL`).
- **Nomes:** campos em `camelCase`, em inglês, iguais aos usados no grafo ([modelo-grafo.md](modelo-grafo.md)).

## Entidades

### Customer

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `id` | UUID | sim | ID canônico |
| `name` | texto | sim | Nome do cliente |
| `document` | texto | sim | Documento (CPF/CNPJ) |
| `createdAt` | data/hora | sim | Criação do cadastro |
| `address` | `Address` | sim | Endereço do cliente (objeto de valor, abaixo) |

#### Address (objeto de valor do Customer)

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `street` | texto | sim | Logradouro |
| `number` | texto (até 20) | sim | Número |
| `city` | texto | sim | Cidade |
| `state` | texto (2 letras) | sim | UF |
| `zipCode` | texto (até 9) | sim | CEP |

O endereço não tem UUID próprio nem linha em `id_mapping`: é identificado pelo cliente (relação 1:1) e criado, alterado e excluído junto com ele. Dois clientes com o mesmo endereço têm dois objetos iguais, e não um endereço compartilhado.

### Account

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `id` | UUID | sim | ID canônico |
| `customerId` | UUID | sim | Titular (`Customer.id`) — relação 1:N |
| `number` | texto | sim | Número da conta |
| `status` | enum | sim | `ATIVA`, `BLOQUEADA` ou `ENCERRADA` |
| `openedAt` | data/hora | sim | Abertura da conta |

### Device

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `id` | UUID | sim | ID canônico |
| `fingerprint` | texto | sim | Identificador do dispositivo (único) |
| `os` | texto | não | Sistema operacional |
| `firstSeenAt` | data/hora | sim | Primeira vez visto |

### AccountDevice (relação N:M entre conta e dispositivo)

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `accountId` | UUID | sim | `Account.id` |
| `deviceId` | UUID | sim | `Device.id` |
| `firstSeen` | data/hora | sim | Primeiro uso da conta nesse dispositivo |
| `lastSeen` | data/hora | sim | Último uso |

Chave: (`accountId`, `deviceId`). Não tem ID próprio.

### Transaction

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `id` | UUID | sim | ID canônico |
| `originAccountId` | UUID | sim | Conta de origem |
| `destinationAccountId` | UUID | sim | Conta de destino |
| `amount` | decimal (texto) | sim | Valor |
| `currency` | texto (3 letras) | sim | Moeda |
| `timestamp` | data/hora | sim | Momento da transação |
| `channel` | texto | sim | Canal (app, web, etc.) |
| `deviceId` | UUID | não | Dispositivo usado na transação (`Device.id`); ausente quando a transação não informa dispositivo |

### RiskDecision

Resultado da avaliação de uma transação. Relação 1:1 com `Transaction`.

| Campo | Tipo | Obrigatório | Descrição |
|---|---|---|---|
| `transactionId` | UUID | sim | `Transaction.id` |
| `score` | inteiro 0–100 | sim | Score calculado pelo motor de regras |
| `decision` | enum | sim | `APROVAR`, `REVISAR` ou `BLOQUEAR` |
| `evaluatedAt` | data/hora | sim | Momento da avaliação |
| `rules` | lista de texto | não | Códigos das regras disparadas, conforme o [catálogo de regras](regras-risco.md); pode conter também `TEMPO_ESGOTADO` |

## Relações

```mermaid
erDiagram
    Customer ||--o{ Account : "possui (1:N)"
    Account }o--o{ Device : "AccountDevice (N:M)"
    Account ||--o{ Transaction : "origem (1:N)"
    Account ||--o{ Transaction : "destino (1:N)"
    Device ||--o{ Transaction : "usado em (0..1 por transação)"
    Transaction ||--o| RiskDecision : "avaliada por (1:1)"
```

## Correspondência entre os modelos

| Canônico | PostgreSQL (JPA) | Neo4j |
|---|---|---|
| `Customer` | tabela `customer` | nó `Customer` |
| `Customer.address` | tabela `address` (FK `customer.address_id`, 1:1) | propriedades `address…` do nó `Customer` |
| `Account` | tabela `account` | nó `Account` + `OWNS` |
| `Device` | tabela `device` | nó `Device` |
| `AccountDevice` | tabela associativa | relacionamento `USES_DEVICE` |
| `Transaction` | tabela `transaction` (`device_id` anulável) | nó `Transaction` + `SENT` + `RECEIVED_BY` (ligação com `Device` a definir em [modelo-grafo.md](modelo-grafo.md)) |
| `RiskDecision` | tabela/colunas de decisão | propriedades `score`, `decision` em `Transaction` |

> Os nomes das tabelas devem ser conferidos com o diagrama de classes do modelo relacional.

## Pontos em aberto

- Valores finais de `status` e `channel`, a confirmar com o grupo no glossário.
