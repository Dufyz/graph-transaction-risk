# Gerador de massa de dados de demonstração

Carrega nos **dois bancos** (PostgreSQL e Neo4j) contas normais e cenários de fraude injetados, para demonstrar a avaliação de risco e as consultas de investigação sem depender do integrador. O código está no módulo `integrador`, pacote `br.ufg.inf.graphtransactionrisk.integrador.massa`.

## Executar

Pré-requisitos: arquivo `.env` na raiz (copie de `.env.example`) e Docker.

```bash
docker compose up -d postgres neo4j        # sobe os bancos
# 1x: abra o app desktop (ele cria as tabelas do PostgreSQL via Hibernate) e feche
mvn -pl apps/integrador -am install -DskipTests # 1x: instala common e integrador no repositório local
mvn -pl apps/integrador exec:java@carga-demo    # carga de demonstração
```

A carga lê as conexões do ambiente ou do `.env` (`POSTGRES_*`, `NEO4J_*`, com os mesmos nomes do `.env.example`). Se as tabelas do desktop não existirem, o comando para com uma mensagem explicando o que fazer.

**Idempotente:** pode ser executada quantas vezes quiser. A cada execução ela apaga a carga anterior e recria tudo com datas relativas a "agora" (as janelas de 1 hora, 24 horas e 7 dias das regras e das consultas continuam encontrando os dados). Só são apagados os dados de demonstração, identificados por prefixo (documento `demo-`, conta `DEMO-`, fingerprint `demo-`); dados cadastrados à mão não são tocados.

**Massa maior.** `GeradorMassa.gerar(semente, base, contasNormais, prefixo)` gera a mesma estrutura com mais contas normais e outro prefixo (documento `sim-`, conta `SIM-`, fingerprint `sim-`, e UUIDs diferentes). É o que o [simulador de latência](latencia.md) usa, carregando só no Neo4j, sem tocar nos dados de demonstração. Com os valores padrão (40 contas, prefixo `demo`), a saída é exatamente a descrita abaixo.

## O que é gerado

Com a semente padrão (42): 60 clientes e contas, 55 dispositivos, 60 usos de dispositivo e 98 transações, todas já avaliadas (92 `APROVAR`, 5 `REVISAR`, 1 `BLOQUEAR`, com score e regras conforme [regras-risco.md](regras-risco.md)).

| Cenário | Contas | O que acontece | Onde aparece |
|---|---|---|---|
| Contas normais | 40 | Transferências pequenas, sem ciclos e com poucas origens por destino | Fundo da demonstração |
| Dispositivo compartilhado | 4 | Quatro contas usam o mesmo dispositivo (`demo-dev-compartilhado-01`) | Consulta 7.1; regra `DISPOSITIVO_COMPARTILHADO` |
| Ciclo de 3 contas | 3 | A → B → C → A com valores de R$ 4.800 a R$ 4.900 | Consulta 7.2; regra `CICLO` (`REVISAR`) |
| Ciclo de 5 contas | 5 | Ciclo com valores acima de R$ 9.000 | Consulta 7.2; `CICLO` + `VALOR_ALTO` (`BLOQUEAR`) |
| Conta-laranja | 8 | Seis contas enviam R$ 11.750 para uma conta, que repassa R$ 10.800 (92%) a uma conta final; a conta-laranja, a conta final e uma das origens compartilham um dispositivo (`demo-dev-compartilhado-02`) | Consulta 7.3; repasses em `REVISAR` |

## Como conferir

No Neo4j Browser (http://localhost:7474), defina os parâmetros e rode as consultas de [modelo-grafo.md](modelo-grafo.md):

```
:param desde => datetime() - duration('P7D')
:param minContas => 2
:param minOrigens => 5
:param razaoRepasse => 0.8
```

| Consulta | Resultado esperado (conferido com Neo4j 5.26) |
|---|---|
| 7.1 Dispositivos compartilhados | 2 dispositivos: `demo-dev-compartilhado-01` com 4 contas e `demo-dev-compartilhado-02` com 3 |
| 7.2 Ciclos de transferência | 2 ciclos, cada um listado uma vez: 5 transferências somando R$ 46.500 e 3 transferências somando R$ 14.550 (a lista `ciclo` termina repetindo a conta inicial) |
| 7.3 Redes de contas-laranja | 1 conta, com 6 origens, entrada de R$ 11.750, saída de R$ 10.800 e razão de repasse de 0,919 |

No grafo ficam 60 `Customer`, 60 `Account`, 55 `Device` e 98 `Transaction`, com 60 `OWNS`, 60 `USES_DEVICE`, 98 `SENT` e 98 `RECEIVED_BY`.

No PostgreSQL, as transações em `REVISAR` (5) alimentam a fila de revisão do analista. Conferência rápida:

```sql
SELECT d.decision, count(*)
FROM risk_decision d
JOIN "transaction" t ON t.id = d.transaction_id
JOIN account a ON a.id = t.origin_account_id
WHERE a.number LIKE 'DEMO-%'
GROUP BY d.decision;   -- APROVAR 92, BLOQUEAR 1, REVISAR 5
```

O `integracao.id_mapping` recebe 273 linhas (60 `Customer`, 60 `Account`, 55 `Device`, 98 `Transaction`). Rodar a carga de novo mantém exatamente essas contagens nos dois bancos (é o que o teste `CargaDemoIntegracaoTest` verifica, com PostgreSQL e Neo4j em containers do Testcontainers: `mvn -pl apps/integrador -am test -Dtest=CargaDemoIntegracaoTest -Dsurefire.failIfNoSpecifiedTests=false`, com o Docker rodando).

## Como funciona

1. `GeradorMassa` cria os dados em memória, de forma determinística (mesma semente e mesmo instante-base geram os mesmos dados). Cada registro tem uma chave estável e o UUID canônico é derivado dela.
2. `CargaPostgres` carrega as tabelas do desktop e o mapeamento de IDs (`integracao.id_mapping`, ver [mapeamento-ids.md](mapeamento-ids.md)) em **uma única transação**.
3. `CargaNeo4j` usa os `MERGE` do modelo do grafo (seção 6), em lotes, com `pgId` e `id` canônico iguais aos do PostgreSQL.

## Limitações

- Não passa pelo integrador (Redis + Camel): grava direto nos dois bancos, para que a API e o desktop tenham dados antes de o integrador ficar pronto.
- Se o PostgreSQL carregar e o Neo4j falhar, basta corrigir o problema e rodar de novo.
- No PowerShell, os acentos da mensagem final podem aparecer trocados (codificação do console); os dados gravados não são afetados.
