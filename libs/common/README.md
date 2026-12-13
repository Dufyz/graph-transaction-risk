# common

Biblioteca Java com o **contrato dos eventos** que os módulos trocam pelo Redis Pub/Sub: o envelope `CrudOperation`, a conversão de e para JSON e os nomes dos canais. Também traz o `PublicadorRedis`, que publica um evento sem bloquear quem chama.

O módulo não acessa banco de dados nem depende dos outros módulos. Dependências: Lettuce (cliente Redis) e Gson (JSON).

O formato do envelope, os tipos de evento e exemplos completos estão em [docs/esquema-eventos.md](../../docs/esquema-eventos.md). Este README explica como o código implementa esse esquema.

## Quem usa

| Módulo | Uso hoje |
|---|---|
| `integrador` | Lê os eventos com `JsonEventos` e valida o envelope `CrudOperation`; assina `Canais.PG_EVENTS` e `Canais.NEO_EVENTS`. Não usa o `PublicadorRedis`: publica em `spd.dlq` com um publicador próprio, porque o envelope de falha tem outro formato. |
| `backoffice-desktop` | Publica em `Canais.PG_EVENTS` pelo `PublicadorRedis`, por meio do `PublicadorEventosRedis`, que converte os eventos do repositório JPA no envelope `CrudOperation`. |
| `risk-api` | Usa o `PublicadorRedis` do `common` para publicar `transaction.decided` em `spd.neo.events` depois de avaliar uma transação. Os cadastros da API não são publicados. |

Ou seja: hoje o desktop e a risk-api criam um `PublicadorRedis` fora dos testes.

## Estrutura

| Classe | Papel |
|---|---|
| `evento.CrudOperation` | Envelope do evento (record): `eventId`, `eventType`, `entityType`, `schemaVersion`, `occurredAt`, `source`, `correlationId`, `payload`. Valida os campos obrigatórios no construtor |
| `evento.CrudOperation.Payload` | `pgId` (eventos do desktop), `canonicalId` (eventos da API) e `data` (campos da entidade; nunca nulo) |
| `evento.CrudOperation.Source` | `DESKTOP` ou `API`, serializados como `"desktop"` e `"api"` |
| `evento.JsonEventos` | `paraJson` e `deJson` (Gson), com datas em ISO-8601 UTC |
| `evento.Canais` | `PG_EVENTS` (`spd.pg.events`), `NEO_EVENTS` (`spd.neo.events`) e `DLQ` (`spd.dlq`) |
| `publicador.PublicadorRedis` | Publica um `CrudOperation` em um canal, de forma assíncrona (Lettuce) |

## Uso

### Criar e serializar um evento

```java
// evento do desktop: eventId, occurredAt e correlationId são gerados
CrudOperation evento = CrudOperation.doDesktop(
        "account.created",                  // eventType
        "Account",                          // entityType
        42L,                                // pgId (guardado como Long)
        Map.of("customerPgId", 7L,
               "number", "0001-2",
               "status", "ATIVA",
               "openedAt", "2026-11-30T12:00:00Z"));

String json = JsonEventos.paraJson(evento);       // {"eventId":"...","source":"desktop",...}
CrudOperation lido = JsonEventos.deJson(json);
lido.payload().data().get("customerPgId");         // 7L: inteiros voltam como Long
```

Há outras duas fábricas:

- `CrudOperation.doDesktop(eventId, occurredAt, eventType, entityType, pgId, data)`: preserva `eventId` e `occurredAt` já gerados;
- `CrudOperation.daApi(eventType, entityType, canonicalId, correlationId, data)`: evento da API, identificado pelo UUID canônico.

Todas usam `schemaVersion` = `CrudOperation.SCHEMA_VERSION` (1). Campo obrigatório nulo ou em branco lança `IllegalArgumentException` com o nome do campo.

### Publicar

```java
PublicadorRedis publicador = PublicadorRedis.deAmbiente(Canais.PG_EVENTS); // REDIS_URI ou redis://localhost:6379; não conecta ainda

publicador.publicar(evento).whenComplete((assinantes, erro) -> {
    // assinantes: quantos clientes receberam a mensagem (0 se ninguém assinava o canal)
    // erro: falha de serialização ou de publicação (também já registrada em log)
});

// no encerramento da aplicação
publicador.close();
```

`deAmbiente` lê `REDIS_URI` só do ambiente do processo (não lê o `.env`). Para outro endereço, use `new PublicadorRedis(redisUri, canal)`.

## Garantias do publicador

- **Não bloqueia.** `publicar` devolve um `CompletableFuture<Long>` na hora; a conexão e o envio acontecem nas threads do Lettuce.
- **Não lança exceção de rede.** Falhas de serialização, de conexão ou de envio completam o futuro com exceção e são registradas em log (`System.Logger`, nível `WARNING`). `publicar(null)` também só falha o futuro.
- **Conexão preguiçosa e única.** A conexão é aberta na primeira publicação, então a aplicação sobe mesmo com o Redis fora do ar. Publicações seguidas ou em paralelo reaproveitam a mesma conexão.
- **Reconexão.** Se a conexão falhar, a publicação seguinte tenta conectar de novo. Com a conexão caída, os comandos são rejeitados em vez de acumulados na memória.
- **`close()`.** Fecha a conexão (também a que ainda está sendo aberta) e desliga o cliente, sem esperar. Pode ser chamado mais de uma vez; depois dele, `publicar` falha o futuro com `IllegalStateException`.

## Limitações

- **Redis Pub/Sub não guarda mensagens.** Um evento publicado sem assinante, ou com o Redis fora do ar, se perde. O publicador não tem fila nem reenvio; o log de falha é o único registro.
- **`deJson` não confere a `schemaVersion`.** JSON sem esse campo é aceito com versão 0; quem rejeita versões desconhecidas é o integrador. Texto vazio ou `null` devolve `null`, sem exceção. Os demais casos de JSON inválido estão na seção 4 de [docs/testes-common.md](../../docs/testes-common.md).
- **Só o desktop e a risk-api publicam.** A risk-api usa o `PublicadorRedis` só para `transaction.decided`; os cadastros dela não são publicados (ver "Quem usa").

## Testes

Na raiz do repositório:

```bash
mvn -pl libs/common verify
```

- **Sem Docker:** os testes de serialização (`CrudOperationTest`, `JsonEventosTest`) e os do publicador com o cliente Lettuce mockado (`PublicadorRedisMockTest`, `PublicadorRedisTest`).
- **Com Docker:** `PublicadorRedisIntegracaoTest` sobe um Redis (`redis:7-alpine`) com Testcontainers e confere que um assinante real recebe o evento. Não precisa de `docker compose` nem de variáveis de ambiente. Sem Docker, o teste aparece como pulado.

O relatório de cobertura fica em `libs/common/target/site/jacoco/index.html`. A estratégia, as classes de teste e os resultados estão em [docs/testes-common.md](../../docs/testes-common.md).

JavaDoc (a saída fica em `libs/common/target/reports/apidocs/`):

```bash
mvn -B -ntp -pl libs/common -am -DskipTests package javadoc:javadoc
```
