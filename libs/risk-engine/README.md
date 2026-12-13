# risk-engine

Biblioteca Java que avalia o risco de uma transação financeira. Recebe uma `Transacao`, aplica cinco regras independentes em paralelo e devolve um **score** de 0 a 100, uma **decisão** (`APROVAR`, `REVISAR` ou `BLOQUEAR`) e os códigos das regras que dispararam.

O módulo não acessa banco de dados. As regras que dependem do histórico consultam o grafo pela interface `ConsultasGrafo`. A implementação sobre o Neo4j é a `ConsultasGrafoNeo4j`, na [`risk-api`](../../apps/risk-api/README.md); nos testes do módulo usa-se um fake. Isso mantém o motor testável sem infraestrutura.

A especificação das regras está em [docs/regras-risco.md](../../docs/regras-risco.md). Este README explica como o código a implementa.

## Estrutura

| Classe | Papel |
|---|---|
| `MotorRisco` | Executa as regras em paralelo, com tempo limite, e calcula score e decisão |
| `Regra` | Interface de uma regra: `codigo()`, `peso()` e `dispara(Transacao)` |
| `Transacao` | Entrada da avaliação (record) |
| `AvaliacaoRisco` | Resultado: `transacaoId`, `score`, `decisao`, `regras`, `completa` (record) |
| `Decisao` | `APROVAR`, `REVISAR`, `BLOQUEAR` e a conversão de score em decisão |
| `ConsultasGrafo` | As quatro consultas ao grafo de que as regras precisam |
| `regra.*` | As cinco regras do catálogo |

## Uso

```java
ConsultasGrafo consultas = ...; // implementação sobre o Neo4j: ConsultasGrafoNeo4j, na risk-api
MotorRisco motor = MotorRisco.padrao(consultas);

Transacao transacao = new Transacao(
        "tx-1",                     // id
        "conta-origem",             // contaOrigemId
        "conta-destino",            // contaDestinoId
        new BigDecimal("9000.00"),  // valor
        "BRL",                      // moeda (opcional)
        Instant.now(),              // momento
        "PIX",                      // canal (opcional)
        "dispositivo-1");           // dispositivoId (opcional)

AvaliacaoRisco avaliacao = motor.avaliar(transacao);
avaliacao.score();    // ex.: 50
avaliacao.decisao();  // ex.: REVISAR
avaliacao.regras();   // ex.: [VALOR_ALTO, DISPOSITIVO_NOVO]
avaliacao.completa(); // false se alguma regra estourou o tempo limite ou falhou
```

`MotorRisco.padrao` usa as cinco regras e os parâmetros padrão. Para outros parâmetros, monte a lista de regras e use o construtor completo:

```java
MotorRisco motor = new MotorRisco(
        List.of(new RegraValorAlto(new BigDecimal("10000.00")), new RegraVelocidade(consultas)),
        Duration.ofMillis(500),  // tempo limite
        40, 70,                  // limites de REVISAR e BLOQUEAR
        Executors.newVirtualThreadPerTaskExecutor());
```

O motor e as regras não guardam estado entre avaliações e podem ser compartilhados por várias threads (na API, o motor é um bean singleton).

## Regras

Cada regra que dispara soma o seu peso ao score. Os pesos foram escolhidos para que **nenhuma regra bloqueie sozinha**: o maior peso é 40 (`CICLO`) e o bloqueio exige 70.

### `VELOCIDADE` (peso 25) — `RegraVelocidade`

Dispara quando a conta de origem enviou **5 ou mais** transações na **última hora**.

- Por quê: rajadas de transferências em pouco tempo são típicas de conta invadida sendo esvaziada.
- Consulta: `transacoesEnviadas(contaOrigem, momento - 1h, momento)`.
- O intervalo é `[momento - janela, momento)`: o fim é exclusivo, então a própria transação avaliada não é contada, mesmo que o integrador já a tenha gravado no grafo.
- Parâmetros: `janela` (1 hora) e `minimo` (5).

### `VALOR_ALTO` (peso 30) — `RegraValorAlto`

Dispara quando o valor é **maior ou igual a R$ 5.000,00**.

- Por quê: valores altos aumentam o prejuízo em caso de fraude.
- Não consulta o grafo.
- A comparação usa `BigDecimal.compareTo`, então `5000` e `5000.00` são tratados como iguais.
- Parâmetro: `limite` (R$ 5.000,00).

### `DISPOSITIVO_NOVO` (peso 20) — `RegraDispositivoNovo`

Dispara quando a conta de origem **nunca usou** o dispositivo da transação, ou quando o **primeiro uso foi há menos de 24 horas**.

- Por quê: um dispositivo desconhecido pode indicar credenciais roubadas usadas em outro aparelho.
- Consulta: `primeiroUsoDispositivo(contaOrigem, dispositivo)`, que devolve o `firstSeen` do relacionamento `USES_DEVICE`.
- Um primeiro uso exatamente 24 horas antes da transação já não conta como novo.
- Transação sem `dispositivoId`: não dispara.
- Parâmetro: `janela` (24 horas).

### `DISPOSITIVO_COMPARTILHADO` (peso 25) — `RegraDispositivoCompartilhado`

Dispara quando o dispositivo da transação também é usado por **2 ou mais outras contas**.

- Por quê: o mesmo aparelho operando várias contas é sinal de rede de contas-laranja.
- Consulta: `outrasContasNoDispositivo(contaOrigem, dispositivo)`, que não conta a própria conta de origem.
- Transação sem `dispositivoId`: não dispara.
- Parâmetro: `minimoOutrasContas` (2).

### `CICLO` (peso 40) — `RegraCiclo`

Dispara quando a transação **fecha um ciclo** de transferências de **3 a 5 contas** nos **últimos 7 dias**.

- Por quê: dinheiro que dá a volta por várias contas e retorna à origem é um padrão de lavagem.
- Consulta: `existeCaminho(contaDestino, contaOrigem, momento - 7 dias, minContas - 1, maxContas - 1)`. A regra procura um caminho já existente do destino de volta à origem; a transação avaliada (origem → destino) é a transferência que falta para fechar o ciclo. Por isso o caminho tem uma transferência a menos que o número de contas: um ciclo de 3 contas é um caminho de 2 transferências mais a transação avaliada.
- Transferência de uma conta para ela mesma não dispara.
- Parâmetros: `janela` (7 dias), `minContas` (3) e `maxContas` (5), com `2 <= minContas <= maxContas`.

## Score e decisão

- **Score** = soma dos pesos das regras que dispararam, limitada a 100.
- **Decisão** (`Decisao.paraScore`), com os limites padrão:

| Score | Decisão |
|---|---|
| 0 – 39 | `APROVAR` |
| 40 – 69 | `REVISAR` |
| 70 – 100 | `BLOQUEAR` |

Exemplos: só `VALOR_ALTO` = 30, `APROVAR`; `VALOR_ALTO` + `DISPOSITIVO_NOVO` = 50, `REVISAR`; `CICLO` + `VALOR_ALTO` = 70, `BLOQUEAR`. A tabela completa está em [docs/regras-risco.md](../../docs/regras-risco.md), seção 3.

## Tempo limite e falhas

Cada regra roda em uma tarefa própria (por padrão, em threads virtuais). O motor espera cada uma por no máximo **300 ms**.

Se uma regra não terminar a tempo, ou lançar exceção (por exemplo, o Neo4j fora do ar), a avaliação é **incompleta**:

- o score considera só as regras que terminaram;
- a decisão é **no mínimo `REVISAR`**; se o score parcial já indicar `BLOQUEAR`, continua `BLOQUEAR`;
- o código `TEMPO_ESGOTADO` é acrescentado ao fim de `regras`, e `completa` fica `false`.

Assim, uma lentidão no grafo nunca aprova automaticamente uma transação que não foi avaliada por inteiro: ela vai para a fila de revisão do analista.

Limitação: o tempo limite não interrompe a regra atrasada. A tarefa continua rodando no executor até a consulta terminar, mas o resultado é ignorado.

## Como estender

### Nova regra

Implemente `Regra` e inclua a instância na lista passada ao `MotorRisco`:

```java
public class RegraCanalNoturno implements Regra {
    public String codigo() { return "CANAL_NOTURNO"; }
    public int peso() { return 10; }
    public boolean dispara(Transacao t) {
        int hora = t.momento().atZone(ZoneId.of("America/Sao_Paulo")).getHour();
        return "PIX".equals(t.canal()) && hora < 6;
    }
}
```

- `dispara` é chamado em paralelo com as outras regras: não guarde estado mutável.
- Uma exceção em `dispara` não derruba a avaliação; ela vira avaliação incompleta.
- Se a regra precisar de outra consulta ao grafo, acrescente o método em `ConsultasGrafo`, implemente-o no fake de testes (`ConsultasGrafoFake`) e na implementação sobre o Neo4j da `risk-api` (`ConsultasGrafoNeo4j`) e documente a consulta Cypher em [docs/modelo-grafo.md](../../docs/modelo-grafo.md), seção 7.4.
- Atualize o catálogo em [docs/regras-risco.md](../../docs/regras-risco.md).

### Outra fonte de dados

Implemente `ConsultasGrafo`. As implementações são chamadas por várias threads ao mesmo tempo. Os testes do módulo usam `ConsultasGrafoFake`, que devolve respostas fixas configuradas pelo teste e registra os argumentos recebidos.

## Compilar, testar e gerar a documentação

Na raiz do repositório:

```bash
mvn -B -ntp -pl libs/risk-engine -am verify
```

O relatório de cobertura fica em `libs/risk-engine/target/site/jacoco/index.html`.

JavaDoc (a saída fica em `libs/risk-engine/target/reports/apidocs/`):

```bash
mvn -B -ntp -pl libs/risk-engine -am -DskipTests package javadoc:javadoc
```
