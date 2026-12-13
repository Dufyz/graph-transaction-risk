# Testes — módulo `risk-engine`

O `risk-engine` decide se uma transação é aprovada, revisada ou bloqueada. Um erro aqui aparece como fraude aprovada ou cliente legítimo bloqueado, e passa despercebido porque não gera exceção. Os testes desta seção conferem três pontos do [catálogo de regras](regras-risco.md):

- **cada regra**: dispara exatamente nas condições do catálogo, inclusive nos limites (5 envios, R$ 5.000,00, 24 horas, 2 outras contas, ciclos de 3 a 5 contas), e consulta o grafo com os argumentos certos;
- **limiares de decisão**: o score vira `APROVAR`, `REVISAR` ou `BLOQUEAR` nas faixas 0–39, 40–69 e 70–100;
- **tempo limite**: uma regra lenta ou com falha nunca aprova a transação; a decisão passa a ser no mínimo `REVISAR`, com o código `TEMPO_ESGOTADO`.

## 1. Estratégia

| Tipo | Ferramentas | Precisa de infraestrutura? | Quando roda |
|---|---|---|---|
| Unitário (regras, decisão, motor) | JUnit 5 e testes parametrizados (`junit-jupiter-params`) | Não | Sempre (`mvn verify` e CI) |

O motor não acessa o Neo4j: as regras consultam o grafo pela interface `ConsultasGrafo`. Nos testes, ela é substituída pelo `ConsultasGrafoFake`, que devolve respostas fixas configuradas pelo teste e registra os argumentos recebidos (conta, dispositivo, início e fim da janela, faixa de transferências). Assim cada teste controla o que o "grafo" responde e confere o que a regra perguntou. A implementação real, com Cypher sobre o Neo4j, é a `ConsultasGrafoNeo4j`, na `risk-api`.

Todas as transações de teste usam o mesmo momento fixo (`2026-11-27T14:00:00Z`, em `Transacoes.MOMENTO`), então as janelas de tempo são comparadas com valores exatos, sem depender do relógio.

Para os testes de tempo limite e de paralelismo, as regras de teste ficam presas em um `CountDownLatch`: o teste decide quando (ou se) a regra termina, em vez de usar `sleep`. O tempo limite nesses testes é de 100 ms, e os latches têm uma espera máxima de 2 a 5 segundos, para que uma falha não trave o build.

## 2. Classes de teste

| Classe | Testes | O que verifica |
|---|---|---|
| `regra.RegraVelocidadeTest` | 6 | Dispara com 5 envios na última hora e não com 4 ou 0; consulta a conta de origem no intervalo `[momento - 1h, momento)` (a própria transação não é contada); janela e mínimo configuráveis. |
| `regra.RegraValorAltoTest` | 6 | Dispara a partir de R$ 5.000,00 (inclusive) e não em R$ 4.999,99; a escala não importa (`5000`, `5000.00` e `5000.000` são iguais); limite configurável. |
| `regra.RegraDispositivoNovoTest` | 10 | Dispara quando a conta nunca usou o dispositivo ou o primeiro uso foi há menos de 24 horas; **não** dispara com primeiro uso exatamente 24 horas antes e dispara 1 segundo antes disso; consulta conta de origem e dispositivo da transação; sem dispositivo não dispara nem consulta o grafo; janela configurável. |
| `regra.RegraDispositivoCompartilhadoTest` | 8 | Dispara com 2 outras contas e não com 1 ou 0; consulta o dispositivo da transação; sem dispositivo não dispara nem consulta o grafo; mínimo configurável. |
| `regra.RegraCicloTest` | 8 | Dispara quando há caminho de volta do destino à origem; procura de 2 a 4 transferências (ciclo de 3 a 5 contas) nos últimos 7 dias; transferência para a própria conta não dispara; faixa de contas inválida é rejeitada; janela e faixa configuráveis, inclusive o ciclo mínimo de 2 contas (1 transferência de volta). |
| `DecisaoTest` | 5 | Limiares padrão nos dois lados de cada fronteira (0, 39, 40, 69, 70, 100); limites configurados; limites iguais eliminam a faixa de `REVISAR`. |
| `MotorRiscoTest` | 19 | Soma dos pesos, teto de 100 e decisão pelos limites (padrão e configurados); **tempo limite**: regra presa vira `REVISAR` com `TEMPO_ESGOTADO`, sem esperar a regra terminar, e um score parcial que já bloqueia continua `BLOQUEAR`; **falha**: exceção em uma regra vira avaliação incompleta sem afetar as outras, e `TEMPO_ESGOTADO` aparece uma única vez; regras rodam em paralelo; a ordem dos códigos segue a ordem das regras, não a de término; motor sem regras aprova; validação dos argumentos; lista de regras imutável; parâmetros padrão iguais aos do catálogo. |
| `CatalogoRegrasTest` | 13 | Com o motor padrão e as cinco regras reais, reproduz cada linha da tabela de exemplos do catálogo (seção 3), mais o caso com as cinco regras (score limitado a 100); confere, para cada regra, que ela sozinha nunca bloqueia. |
| `TransacaoTest` | 2 | Campos obrigatórios (`id`, contas, `valor`, `momento`) rejeitados quando nulos, com o nome do campo; moeda, canal e dispositivo opcionais. |
| `AvaliacaoRiscoTest` | 2 | A lista de regras é copiada e imutável; `transacaoId`, `decisao` e `regras` são obrigatórios. |

## 3. Como rodar

Na raiz do repositório:

```bash
mvn -B -ntp -pl libs/risk-engine -am verify
```

Não há teste que dependa de serviço externo: o resultado é o mesmo localmente e no CI. O relatório de cobertura fica em `libs/risk-engine/target/site/jacoco/index.html`.

Só uma classe:

```bash
mvn -B -ntp -pl libs/risk-engine -am test -Dtest=MotorRiscoTest -Dsurefire.failIfNoSpecifiedTests=false
```

## 4. Casos de fronteira cobertos

| Regra ou etapa | Fronteira | Resultado esperado |
|---|---|---|
| `VELOCIDADE` | 4 e 5 envios na janela | 4 não dispara, 5 dispara |
| `VELOCIDADE` | fim da janela | a consulta termina no momento da transação, com fim exclusivo, para não contar a própria transação |
| `VALOR_ALTO` | R$ 4.999,99 e R$ 5.000,00 | 4.999,99 não dispara, 5.000,00 dispara |
| `DISPOSITIVO_NOVO` | primeiro uso há exatamente 24 h | não dispara |
| `DISPOSITIVO_NOVO` | primeiro uso há 24 h menos 1 s | dispara |
| `DISPOSITIVO_NOVO` / `DISPOSITIVO_COMPARTILHADO` | transação sem dispositivo | não dispara e não consulta o grafo |
| `DISPOSITIVO_COMPARTILHADO` | 1 e 2 outras contas | 1 não dispara, 2 dispara |
| `CICLO` | origem igual ao destino | não dispara e não consulta o grafo |
| Decisão | scores 39/40 e 69/70 | `APROVAR`/`REVISAR` e `REVISAR`/`BLOQUEAR` |
| Score | soma acima de 100 | limitado a 100 |
| Tempo limite ou falha | score parcial 0 ou 30 | `REVISAR` (nunca `APROVAR`) |
| Tempo limite | score parcial 70 | continua `BLOQUEAR` |

## 5. Limitações

- **O grafo é simulado.** O `ConsultasGrafoFake` devolve o que o teste manda. Os testes garantem que cada regra pergunta a coisa certa e decide bem a partir da resposta, mas não que as consultas Cypher respondam certo. As consultas Cypher são testadas contra um Neo4j real na `risk-api` (`ConsultasGrafoNeo4jTest`).
- **O tempo limite de 300 ms não é medido com o Neo4j real.** Os testes usam 100 ms e regras presas em latch. A latência real das consultas é medida pelo simulador de transações.
- **A regra atrasada não é interrompida.** Depois do tempo limite o motor ignora o resultado, mas a tarefa continua no executor até terminar. Os testes liberam o latch ao final para não deixar threads presas; em produção, uma consulta lenta continua ocupando uma thread virtual e uma conexão com o Neo4j.
- **Testes com concorrência dependem do agendador.** Os testes de paralelismo usam esperas máximas de alguns segundos. Em uma máquina muito sobrecarregada uma regra pode não começar a tempo e o teste falhar; não aconteceu nas execuções repetidas.
