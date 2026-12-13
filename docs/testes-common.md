# Testes — módulo `common`

O módulo `common` é usado por todos os outros: o desktop e a API publicam eventos com ele, e o integrador lê esses eventos. Se o formato do JSON mudar sem querer, ou se o publicador travar quando o Redis cair, o problema aparece longe de onde foi causado. Os testes desta seção protegem os dois pontos:

- **serialização do evento** (`CrudOperation` e `JsonEventos`): o JSON tem de seguir o envelope do esquema de eventos e voltar para objeto sem perda;
- **publicador** (`PublicadorRedis`): publicar nunca bloqueia nem lança exceção de rede, abre uma única conexão, reconecta depois de uma falha e fecha os recursos no `close()`.

## 1. Estratégia

| Tipo | Ferramentas | Precisa de infraestrutura? | Quando roda |
|---|---|---|---|
| Unitário (serialização) | JUnit 5, testes parametrizados (`junit-jupiter-params`) | Não | Sempre (`mvn verify` e CI) |
| Unitário (publicador) | JUnit 5 e Mockito 5.25.0, com o cliente Lettuce mockado | Não | Sempre (`mvn verify` e CI) |
| Integração | JUnit 5, Testcontainers e Redis real (`redis:7-alpine`) | Sim (Docker) | Sempre que houver Docker, inclusive no CI; sem Docker, aparece como pulado |

O `PublicadorRedis` tem um construtor package-private, `PublicadorRedis(RedisClient, RedisURI, String)`, que recebe o cliente Lettuce já criado. O construtor público continua criando e configurando o cliente como antes e delega a esse construtor. Nos testes, o cliente injetado é um mock do Mockito. O `connectAsync` devolve um `ConnectionFuture` montado com `ConnectionFuture.from(...)` sobre um `CompletableFuture` que o teste controla: o teste decide se a conexão completa, falha ou fica pendente, e em que momento. Assim os cenários de falha e de concorrência rodam sem rede e com resultado sempre igual.

Os exemplos de contrato ficam em `common/src/test/resources/eventos/`:

| Arquivo | Origem | Conteúdo |
|---|---|---|
| `account-created.json` | desktop (`source: "desktop"`) | `pgId` 42; `data` com `customerPgId`, `number`, `status` e `openedAt` |
| `transaction-decided.json` | API (`source: "api"`) | `canonicalId`; `data` com `score` 70, `decision` BLOQUEAR, `evaluatedAt` e `rules` `["VALOR_ALTO", "CICLO"]` |

## 2. Classes de teste

| Classe | Testes | O que verifica |
|---|---|---|
| `evento.CrudOperationTest` | 24 | Envelope gerado pelas fábricas `doDesktop` e `daApi`; `pgId` `Integer` guardado como `Long`; `data` nulo vira mapa vazio; dois eventos seguidos têm `eventId` e `correlationId` diferentes; `schemaVersion` é 1; teste parametrizado (12 casos) com cada campo obrigatório nulo ou em branco, que deve lançar `IllegalArgumentException` com o nome do campo. |
| `evento.JsonEventosTest` | 23 | `Instant` em ISO-8601 UTC com `Z`, também quando criado em outro fuso; `source` como `"desktop"`/`"api"`; inteiros voltam como `Long` (inclusive acima de 2⁵³) e decimais como `Double`; `amount` em texto mantém `"5200.00"`; acentos e `<`, `>`, `&`, `'`, `=` sem escape; leitura dos dois exemplos de contrato campo a campo, e reescrita que produz o mesmo JSON; comportamento com JSON inválido (seção 4). |
| `publicador.PublicadorRedisMockTest` | 15 | `publish(canal, json)` com o canal e o JSON exatos (comparados com `JsonEventos.paraJson`) e o futuro com o número de assinantes; uma única conexão para publicações seguidas, para publicações durante a conexão e para 20 publicações em paralelo; falha na conexão (tardia ou imediata, regressão do PR #61) falha o futuro sem lançar exceção e a próxima publicação reconecta; falha no `publish` mantém a conexão; `publicar(null)` falha com `NullPointerException` sem conectar; `close()` fecha a conexão (também a que ainda estava sendo aberta) e desliga o cliente; depois do `close()`, publicar falha com `IllegalStateException` sem conectar; `close()` duas vezes não quebra. |
| `publicador.PublicadorRedisTest` | 3 | Construtor público rejeita URI ou canal nulos; `deAmbiente` e o construtor público criam o publicador sem conectar; publicador fechado não publica. |
| `publicador.PublicadorRedisIntegracaoTest` | 1 | **Integração** com Redis em container (Testcontainers): um assinante real recebe o evento publicado e o JSON volta igual ao enviado. |

## 3. Como rodar

```powershell
mvn -pl libs/common test
```

O teste de integração sobe o próprio Redis em container com o Testcontainers, então basta o Docker estar rodando; não é preciso `docker compose` nem variáveis de ambiente. Sem Docker, ele aparece como pulado e os demais rodam normalmente.

Para gerar também o relatório de cobertura, use `verify` no lugar de `test` (é o que o CI roda). O relatório fica em `libs/common/target/site/jacoco/index.html`.

```powershell
mvn -pl libs/common verify
```

## 4. Comportamentos documentados pelos testes

Os testes de leitura de JSON inválido registram o comportamento **atual** do Gson 2.11 com o `JsonEventos`. Alguns pontos merecem atenção de quem consome os eventos (o integrador):

| Entrada | Resultado atual |
|---|---|
| JSON malformado ou com estrutura errada (ex.: um array) | `JsonSyntaxException` |
| JSON sem um campo obrigatório (ex.: `eventType`) | `RuntimeException` genérica ("Failed to invoke constructor…"), com a `IllegalArgumentException` da validação como causa |
| `source` com valor desconhecido (ex.: `"mobile"`) | O Gson lê como `null`, e a validação rejeita (mesma `RuntimeException` com causa `IllegalArgumentException`) |
| `occurredAt` que não é data ISO-8601 | `DateTimeParseException`, sem ser embrulhada pelo Gson |
| JSON sem `schemaVersion` | Aceito, com `schemaVersion` = 0 |
| Texto vazio ou `null` | `deJson` devolve `null`, sem exceção |
| Campos desconhecidos | Ignorados |

## 5. Limitações

- **Redis Pub/Sub não guarda mensagens.** O teste de integração assina o canal antes de publicar. Um evento publicado sem assinante, ou com o Redis fora do ar, se perde. Os testes verificam que o publicador não trava nem lança exceção nesse caso, mas não há como recuperar o evento.
- **Os logs de falha não são verificados.** O `PublicadorRedis` registra as falhas com `System.Logger`, e os testes conferem só o futuro devolvido e as chamadas ao Lettuce, não o texto nem o nível do log. Durante os testes, as advertências aparecem no console, e isso é esperado.
- **O mock não reproduz o Lettuce real.** Reconexão automática, timeout de conexão (2 s) e `REJECT_COMMANDS` são configurações do cliente real e só são exercitados pelo teste de integração.
- **Aviso do Mockito no JDK 25.** O Mockito se anexa como agente Java em tempo de execução, e o JDK avisa que esse carregamento dinâmico será bloqueado por padrão em uma versão futura. Hoje é só um aviso e o build passa. A primeira classe que usa mocks leva alguns segundos a mais por causa dessa inicialização.
