# Tratamento de falhas do integrador

Como o integrador lida com eventos que não consegue aplicar: *retry* com *backoff*, fila de mensagens com erro (*dead-letter*, DLQ) persistente e ressincronização por reprocessamento. O critério de pronto é: parar o Neo4j, reiniciá-lo, e os dados convergem.

O código fica no pacote `integrador/.../integrador/falhas`; as regras de retry são declaradas na `RotaRoteamento`.

## 1. Fluxo

```mermaid
flowchart LR
    ev["Evento<br/>(spd.pg.events ou spd.neo.events)"] --> rota["Rota Camel"]
    rota -- ok --> fim["APLICADO / OBSOLETO / DUPLICADO"]
    rota -- "EventoInvalidoException" --> dlq
    rota -- "outra exceção" --> retry{"retry<br/>com backoff"}
    retry -- "deu certo" --> fim
    retry -- "esgotou" --> dlq["integracao.dead_letter<br/>+ publica em spd.dlq"]
    dlq -- "PENDENTE" --> rep["Reprocessador<br/>(partida + a cada 30 s)"]
    rep -- "reenvia por direct:crud" --> rota
```

1. **Evento inválido** (JSON malformado, envelope incompleto, `schemaVersion` desconhecido, tipo sem tradutor, dados que não montam a entidade): vai direto para a DLQ com status `INVALIDO`, sem retry, porque tentar de novo não muda o resultado.
2. **Falha transitória** (qualquer outra exceção: Neo4j fora do ar, `SQLException` do PostgreSQL, falha ao consultar ou registrar `processed_event`, pai ainda não sincronizado no PostgreSQL no sentido API → PostgreSQL...): o Camel tenta de novo com *backoff* exponencial. Se uma das tentativas der certo, nada vai para a DLQ. Esgotadas as tentativas, o evento vai para a DLQ com status `PENDENTE`.
   - Exceções marcadas com `SemRetry` não são repetidas pela rota e vão direto para a DLQ como `PENDENTE` (o reprocessador ainda as tenta). Hoje é o caso da violação de restrição no PostgreSQL (`RestricaoNegocioException`: documento, número de conta ou *fingerprint* duplicado, chave estrangeira) e da decisão de risco que cita regra fora do catálogo (`RegraDesconhecidaException`). Ver [sincronizacao-api-postgres.md](sincronizacao-api-postgres.md).
3. **DLQ**: o evento é gravado em `integracao.dead_letter` (com o JSON original exato) e um envelope é publicado em `spd.dlq`. Falha ao gravar ou ao publicar é registrada em log (ERROR, com o `eventId` e o início do JSON) e não derruba a rota nem a escuta.
4. **Ressincronização**: o reprocessador lê as dead letters `PENDENTE`, da mais antiga para a mais nova, e as reenvia pela rota normal. A idempotência já existente garante que o reenvio não duplica nem sobrescreve um dado mais novo ([mapeamento-ids.md](mapeamento-ids.md)): evento já registrado em `processed_event` termina como `DUPLICADO`, e evento mais antigo que o último aplicado termina como `OBSOLETO`.

### Por que o retry do Camel é seguro aqui

O *redelivery* do Camel reexecuta só o processador que falhou, não a rota inteira. Isso não deixa estado inconsistente:

- Nenhum processador altera a troca antes de lançar a exceção.
- A tradução só cria mapeamentos em `id_mapping` (`resolverOuCriar`), operação idempotente.
- A escrita no Neo4j roda dentro de `aplicarSeMaisRecente`: se ela falhar, a transação do PostgreSQL é desfeita e `last_occurred_at` não avança, então a retentativa não vira `OBSOLETO` por engano.
- O `RegistradorProcessado` é o último passo: o evento só entra em `processed_event` depois de uma escrita bem-sucedida. Se só o registro falhar, a retentativa repete só o registro (`INSERT ... ON CONFLICT DO NOTHING`), sem escrever de novo no Neo4j.
- Se o commit no PostgreSQL falhar depois de a escrita no Neo4j ter sido confirmada, a próxima tentativa repete a escrita; os comandos são `MERGE`/`SET`/`DETACH DELETE`, que podem ser repetidos sem efeito extra.

O EIP `idempotentConsumer` do Camel continua sem uso: ele confirmaria o evento no repositório mesmo depois de uma falha tratada.

## 2. Status de uma dead letter

| Status | Quando | O reprocessador... |
|---|---|---|
| `PENDENTE` | Falha transitória depois de esgotar o retry, ou reprocesso que falhou de novo | reenvia a cada ciclo |
| `INVALIDO` | Evento inválido (na entrada ou ao ser reprocessado) | nunca lê |
| `REPROCESSADO` | Reprocesso terminou com `APLICADO`, `OBSOLETO` ou `DUPLICADO` | nunca lê |
| `ABANDONADO` | Atingiu o limite de reprocessos com falha (padrão 10) | nunca lê; fica para análise manual |

## 3. Tabela `integracao.dead_letter`

Criada pelo mesmo script do restante do schema de integração ([`schema-integracao.sql`](../apps/integrador/src/main/resources/db/schema-integracao.sql), aplicado por `MapeadorIdsJdbc.garantirEsquema()` na partida).

| Coluna | Tipo | Descrição |
|---|---|---|
| `id` | `BIGSERIAL` | Chave; é o `dlqId` do envelope |
| `canal` | `VARCHAR(100)` | Canal Redis de origem (o reprocesso reenvia com o mesmo canal) |
| `event_id` | `UUID`, nulo | `eventId` do envelope; nulo se o JSON não permitiu lê-lo |
| `event_type`, `entity_type` | `VARCHAR(100)`, nulos | Lidos do envelope quando possível |
| `status` | `VARCHAR(20)` | `PENDENTE`, `INVALIDO`, `REPROCESSADO` ou `ABANDONADO` (`CHECK`) |
| `erro` | `TEXT` | Última falha: classe e mensagem da exceção (sem o JSON, até 1.000 caracteres) |
| `tentativas` | `INT` | Tentativas na entrega original (1 + retentativas) |
| `reprocessos` | `INT` | Reprocessos que falharam |
| `criado_em`, `atualizado_em` | `TIMESTAMPTZ` | Entrada na DLQ e última alteração |
| `evento` | `TEXT` | O JSON original, exatamente como chegou do Redis |

Quando o `ValidadorEnvelope` recusa o evento, `event_id`, `event_type` e `entity_type` são lidos de forma tolerante do próprio JSON (por exemplo, um evento com `schemaVersion` 2 ainda tem o `eventId` gravado). Um JSON malformado é gravado do mesmo jeito, com esses campos nulos.

Um reprocesso que falha atualiza **a mesma linha** (`reprocessos + 1`, `erro`, `status`, `atualizado_em`): o reenvio leva o header `dlqId`, e com ele a `onException` da rota não grava nem publica de novo.

## 4. Envelope publicado em `spd.dlq`

Publicado uma vez, quando o evento entra na DLQ, por uma conexão Redis de publicação própria (separada da conexão de assinatura da `EscutaRedis`, que em modo *subscribe* não pode publicar). O `PublicadorRedis` do módulo common não foi reutilizado porque só publica `CrudOperation`.

```json
{
  "dlqId": 17,
  "canal": "spd.pg.events",
  "eventId": "7d444840-9dc0-11d1-b245-5ffdce74fad2",
  "eventType": "customer.created",
  "entityType": "Customer",
  "status": "PENDENTE",
  "erro": "ServiceUnavailableException: Unable to establish connection in 2000ms",
  "tentativas": 4,
  "falhouEm": "2026-12-06T22:41:03.512Z",
  "evento": "{\"eventId\":\"7d444840-...\",\"eventType\":\"customer.created\", ...}"
}
```

- `evento` é uma *string* com o JSON original, e não um objeto: o evento pode ser justamente um JSON malformado.
- Campos desconhecidos vão como `null`. `dlqId` é `null` se a gravação no PostgreSQL falhou.
- O integrador **não** assina `spd.dlq` (`IntegradorMain.CANAIS` tem só `spd.pg.events` e `spd.neo.events`, e a `EscutaRedis` recusa o canal), para não criar um laço.

## 5. Configuração

Variáveis de ambiente (ou do `.env`), todas opcionais. Valor não numérico ou fora da faixa faz o integrador sair na partida com uma mensagem que cita a variável.

| Variável | Padrão | Faixa | Descrição |
|---|---|---|---|
| `INTEGRADOR_RETRY_MAX` | `3` | 0 a 20 | Retentativas depois da 1ª tentativa (0 desliga o retry) |
| `INTEGRADOR_RETRY_ATRASO_MS` | `200` | ≥ 0 | Espera antes da 1ª retentativa |
| `INTEGRADOR_RETRY_MULTIPLICADOR` | `2` | ≥ 1 | Fator do *backoff* exponencial |
| `INTEGRADOR_RETRY_ATRASO_MAX_MS` | `2000` | ≥ atraso inicial | Teto de cada espera |
| `INTEGRADOR_REPROCESSO_INTERVALO_S` | `30` | ≥ 1 | Intervalo entre ciclos de reprocessamento |
| `INTEGRADOR_REPROCESSO_LIMITE` | `10` | ≥ 1 | Reprocessos com falha até virar `ABANDONADO` |

Com os padrões, as esperas são 200 + 400 + 800 ms = 1,4 s. Somando as 4 tentativas, um evento com o Neo4j fora do ar ocupa a thread de entrega por cerca de 5 s no pior caso: para isso o driver do Neo4j do integrador usa tempo limite de conexão de 2 s e limita a 1 s as novas tentativas internas de `executeWrite` (o padrão do driver é insistir por até 30 s, o que multiplicaria esse tempo).

## 6. Operação

**Inspecionar** (no PostgreSQL):

```sql
-- resumo por status
SELECT status, count(*) FROM integracao.dead_letter GROUP BY status;

-- as mais recentes, sem o JSON
SELECT id, canal, event_id, event_type, entity_type, status, tentativas, reprocessos, erro, atualizado_em
  FROM integracao.dead_letter ORDER BY id DESC LIMIT 20;

-- o evento original de uma dead letter
SELECT evento FROM integracao.dead_letter WHERE id = 17;
```

Para acompanhar as falhas em tempo real: `redis-cli SUBSCRIBE spd.dlq`.

**Reprocessar.** As `PENDENTE` são reprocessadas sozinhas: uma vez na partida do integrador e depois a cada `INTEGRADOR_REPROCESSO_INTERVALO_S`. O ciclo lê até 100 por vez e para na primeira falha transitória (o destino provavelmente continua fora; as demais ficam para o próximo ciclo). Um ciclo nunca roda junto com outro. Para devolver ao reprocessamento uma dead letter `ABANDONADO` (ou `INVALIDO`, depois de corrigir a causa):

```sql
UPDATE integracao.dead_letter SET status = 'PENDENTE', reprocessos = 0, atualizado_em = now() WHERE id = 17;
```

Ela será reenviada no próximo ciclo, ou na próxima partida do integrador.

## 7. Testes

- **Unitários** (Camel de verdade, dublês, sem Docker): `TratamentoFalhasRotaTest` (N retentativas e depois DLQ; sucesso na 2ª tentativa sem dead letter; inválido direto, sem retry; JSON malformado gravado sem `eventId`; falha no PostgreSQL ou no Redis da DLQ não derruba a rota; reenvio com `dlqId` sem retry e sem linha nova; tempo de *backoff*), `ReprocessadorTest` (`REPROCESSADO`, `PENDENTE` com `reprocessos + 1` na mesma linha, `ABANDONADO` no limite, `INVALIDO` ignorado, `DUPLICADO` e `OBSOLETO` contam como sucesso, ciclo não concorrente), `ConfiguracaoFalhasTest`, `PublicadorDlqRedisTest`, `RepositorioDeadLetterJdbcTest`; `IntegradorMainTest` cobre que `spd.dlq` não é assinado.
- **Integração** (Testcontainers): `RepositorioDeadLetterJdbcIntegracaoTest` (tabela criada por `garantirEsquema`, leitura e atualização) e `ConvergenciaFalhasTest`, o critério de pronto: com o Neo4j do container pausado (`docker pause`, que mantém a porta mapeada), um evento publicado no Redis vira dead letter `PENDENTE` e aparece em `spd.dlq`; com o Neo4j de volta, o reprocessamento cria o nó, registra o evento e marca a linha como `REPROCESSADO`.

## 8. Limitações

- **Pub/Sub não guarda mensagens.** Eventos publicados enquanto o integrador está fora do ar (ou desconectado do Redis) se perdem antes de chegar à rota; a DLQ só cobre o que o integrador recebeu. A mitigação seria uma tabela *outbox* no PostgreSQL ([esquema-eventos.md](esquema-eventos.md)).
- **O retry bloqueia a thread de entrega.** A `EscutaRedis` entrega uma mensagem por vez, em uma única thread, para preservar a ordem; durante o retry de um evento os seguintes esperam (cerca de 5 s no pior caso, com os padrões). Por isso o retry é curto e quedas longas ficam com o reprocessamento.
- **Ordem entre DLQ e eventos novos.** Um evento reprocessado chega depois de eventos mais novos da mesma entidade. Para `created`/`updated`/`deleted` isso é resolvido pelo controle de `last_occurred_at` (vira `OBSOLETO`); para `account_device.linked`/`unlinked`, que não têm esse controle, a ordem não é garantida (mesma limitação da regra 7 de [mapeamento-ids.md](mapeamento-ids.md)).
- **Reprocessador e entrega em paralelo.** O reprocessador roda na própria thread, ao mesmo tempo que a entrega normal. Os repositórios são sincronizados e a linha de `id_mapping` fica travada durante a escrita; no pior caso (o mesmo evento reprocessado e reentregue ao mesmo tempo), a escrita idempotente no Neo4j é repetida.
- **Sem reconstrução do Neo4j a partir do PostgreSQL.** A convergência depende de o evento ter chegado ao integrador. Dados perdidos antes disso (Pub/Sub) ou um Neo4j apagado não são reconstruídos a partir das tabelas de negócio; isso fica como trabalho futuro (uma carga completa ao estilo da `CargaDemo`).
- **Sem circuit breaker.** Com o Neo4j fora do ar, cada evento novo passa por todas as tentativas antes de ir para a DLQ; não há um estado "aberto" que mande direto para a DLQ.
- **Neo4j congelado.** Os tempos limite do driver cobrem conexão e handshake, mas não uma resposta que nunca chega numa conexão já aberta; um Neo4j travado (e não parado) pode segurar a thread de entrega por mais tempo.
- **Evento repetido na entrada.** Se o mesmo evento chegar de novo pelo Redis e falhar de novo, ele gera outra linha na DLQ (a deduplicação vale só para o reenvio feito pelo reprocessador). O reprocessamento de uma delas registra o evento, e a outra termina como `DUPLICADO`.
