# Catálogo de regras de risco

O `risk-engine` avalia cada transação aplicando um conjunto de regras independentes. Cada regra que dispara soma o seu peso ao score; o score final define a decisão (`APROVAR`, `REVISAR` ou `BLOQUEAR`). Os códigos das regras disparadas são gravados em `RiskDecision.rules` (ver [modelo-canonico.md](modelo-canonico.md)).

## 1. Regras

| Código | Regra | Dispara quando | Peso |
|---|---|---|---|
| `VELOCIDADE` | Velocidade | A conta de origem enviou **5 ou mais** transações na última **1 hora**, sem contar a transação avaliada | 25 |
| `VALOR_ALTO` | Valor alto | O valor da transação é **maior ou igual a R$ 5.000,00** | 30 |
| `DISPOSITIVO_NOVO` | Dispositivo novo | A conta de origem nunca usou o dispositivo da transação, ou o primeiro uso foi há **menos de 24 horas** | 20 |
| `DISPOSITIVO_COMPARTILHADO` | Dispositivo compartilhado | O dispositivo da transação também é usado por **2 ou mais** outras contas | 25 |
| `CICLO` | Ciclo de transferências | Já existe um caminho de transferências da conta de destino de volta à conta de origem nos últimos **7 dias**, de modo que a transação fecha um ciclo de **3 a 5 contas** | 40 |

### Consultas no grafo

Cada regra que depende do histórico consulta o Neo4j (ver [modelo-grafo.md](modelo-grafo.md), seção 7.4):

| Regra | Dado consultado |
|---|---|
| `VELOCIDADE` | Quantidade de `(:Account)-[:SENT]->(:Transaction)` da conta de origem com `timestamp` dentro da janela |
| `VALOR_ALTO` | Nenhum (usa só o valor da transação) |
| `DISPOSITIVO_NOVO` | `firstSeen` do relacionamento `USES_DEVICE` entre a conta de origem e o dispositivo |
| `DISPOSITIVO_COMPARTILHADO` | Quantidade de outras contas com `USES_DEVICE` para o mesmo dispositivo |
| `CICLO` | Existência de caminho `(destino)-[:SENT\|RECEIVED_BY*4..8]->(origem)` com transações dentro da janela |

No `CICLO`, cada transferência ocupa 2 saltos. Somando a transação avaliada (origem → destino), um caminho de 4 a 8 saltos forma um ciclo de 3 a 5 contas, como na consulta 7.2 do modelo do grafo.

## 2. Score

- O score é a **soma dos pesos** das regras que dispararam, limitada a **100**.
- Regras que não dispararam não somam nada.
- O score é um inteiro de 0 a 100, como em `RiskDecision.score`.

## 3. Decisão

| Score | Decisão |
|---|---|
| 0 – 39 | `APROVAR` |
| 40 – 69 | `REVISAR` |
| 70 – 100 | `BLOQUEAR` |

Exemplos:

| Regras disparadas | Score | Decisão |
|---|---|---|
| nenhuma | 0 | `APROVAR` |
| `VALOR_ALTO` | 30 | `APROVAR` |
| `VALOR_ALTO` + `DISPOSITIVO_NOVO` | 50 | `REVISAR` |
| `CICLO` | 40 | `REVISAR` |
| `CICLO` + `DISPOSITIVO_COMPARTILHADO` | 65 | `REVISAR` |
| `CICLO` + `VALOR_ALTO` | 70 | `BLOQUEAR` |
| `VELOCIDADE` + `VALOR_ALTO` + `DISPOSITIVO_NOVO` | 75 | `BLOQUEAR` |

Uma única regra nunca bloqueia sozinha: o bloqueio exige pelo menos dois sinais de risco.

## 4. Tempo limite

- A avaliação tem **tempo limite de 300 ms**, contado desde o início da avaliação no `risk-engine`.
- As regras são executadas em paralelo.
- Se alguma regra não terminar dentro do tempo limite, ou falhar, a avaliação é considerada **incompleta**:
  - o score considera apenas as regras que terminaram;
  - a decisão é **no mínimo `REVISAR`** (se o score parcial já indicar `BLOQUEAR`, a decisão continua `BLOQUEAR`);
  - o código `TEMPO_ESGOTADO` é incluído em `RiskDecision.rules`.

Assim, uma lentidão no Neo4j nunca aprova automaticamente uma transação que não foi totalmente avaliada; ela vai para a fila de revisão do analista.

## 5. Parâmetros

Os valores abaixo são o padrão e podem ser ajustados por configuração:

| Parâmetro | Padrão |
|---|---|
| Janela da `VELOCIDADE` | 1 hora |
| Quantidade mínima da `VELOCIDADE` | 5 transações |
| Limite do `VALOR_ALTO` | R$ 5.000,00 |
| Janela do `DISPOSITIVO_NOVO` | 24 horas |
| Mínimo de outras contas no `DISPOSITIVO_COMPARTILHADO` | 2 |
| Janela do `CICLO` | 7 dias |
| Limite de `APROVAR` | score < 40 |
| Limite de `BLOQUEAR` | score ≥ 70 |
| Tempo limite da avaliação | 300 ms |
