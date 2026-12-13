# risk-api

API REST (Spring Boot) de **avaliação de risco** de transações e de **investigação de fraude** sobre o grafo Neo4j. Ela lê o grafo, avalia transações com o [`risk-engine`](../../libs/risk-engine/README.md) e publica a decisão no Redis para o [`integrador`](../integrador/README.md) gravar no PostgreSQL.

A API **não cadastra** clientes, contas, dispositivos nem transações: o cadastro é feito no desktop (PostgreSQL) e o integrador o leva ao grafo. Os endpoints de consulta são somente leitura; a única escrita é a decisão de risco, gravada em uma transação que já existe no grafo.

## Documentação interativa (Swagger)

Com a API no ar:

| O quê | Endereço |
|---|---|
| Swagger UI | <http://localhost:8080/swagger-ui/index.html> |
| Especificação OpenAPI (JSON) | <http://localhost:8080/v3/api-docs> |

A Swagger UI lista todos os endpoints abaixo, com parâmetros, exemplos e códigos de resposta, e permite chamá-los pelo navegador ("Try it out").

## Endpoints

| Método e caminho | Descrição |
|---|---|
| `POST /transactions/evaluate` | Avalia uma transação: devolve `score`, `decisao`, `regras` e `completa`. Grava a decisão na transação (se ela existe no grafo) e publica `transaction.decided`. O cabeçalho `Server-Timing` informa o tempo do motor e o da gravação. |
| `GET /customers`, `GET /customers/{id}` | Clientes do grafo. |
| `GET /accounts`, `GET /accounts/{id}` | Contas. |
| `GET /devices`, `GET /devices/{id}` | Dispositivos. |
| `GET /transactions`, `GET /transactions/{id}` | Transações, com `score` e `decision` quando já avaliadas. |
| `GET /investigation/shared-devices` | Dispositivos usados por várias contas (`minAccounts`, padrão 2). |
| `GET /investigation/shared-devices/{dispositivo}/accounts` | Contas e titulares de um dispositivo (por id ou fingerprint). |
| `GET /investigation/cycles` | Ciclos de transferência (`since`, `minTransfers`, `maxTransfers`, `limit`). Responde `503` se a consulta passar do tempo máximo. |
| `GET /investigation/mule-accounts` | Contas-laranja (`since`, `minOrigins`, `transferRatio`). |

As listagens são paginadas (`page`, `size` e `sort`; 50 por página por padrão). Parâmetros inválidos respondem `400` e recurso inexistente, `404`.

Exemplo de avaliação (os ids vêm de `GET /transactions/{id}`):

```bash
curl -X POST localhost:8080/transactions/evaluate \
  -H 'Content-Type: application/json' \
  -d '{"id":"<uuid da transação>","contaOrigemId":"<id>","contaDestinoId":"<id>","valor":9100.00,"canal":"PIX"}'
```

Só `contaOrigemId`, `contaDestinoId` e `valor` são obrigatórios. Se `id` for omitido, a API gera um UUID, avalia e **não** grava nem publica nada (a transação não existe no grafo). A decisão só é gravada e publicada quando o `id` é de uma transação já sincronizada e é um UUID.

## Estrutura

Pacote base: `br.ufg.inf.graphtransactionrisk.api`.

| Pacote | Papel |
|---|---|
| `controlador` | Controllers REST e tratamento de erros (`400`/`404`). |
| `dto` | Entrada (`AvaliacaoRequisicao`) e saída (`Resposta`, `InvestigacaoDto`) da API. |
| `modelo` | Nós do grafo (`Cliente`, `Conta`, `Dispositivo`, `Transacao`) mapeados com Spring Data Neo4j. |
| `repositorio` | Repositórios Spring Data Neo4j e a gravação da decisão (`gravarDecisao`, que usa `MATCH` e nunca cria nós). |
| `servico` | `AvaliacaoServico` (avalia, grava e publica) e `InvestigacaoServico` (consultas 7.1 a 7.3 do [modelo do grafo](../../docs/modelo-grafo.md)). |
| `risco` | `ConsultasGrafoNeo4j` (as consultas do motor sobre o Neo4j) e a configuração do `MotorRisco`. |
| `eventos` | Publicador Redis de `spd.neo.events`. |
| `doc` | Metadados do OpenAPI. |

## Como rodar

Pré-requisitos: Java 25, Maven e Docker. O passo a passo completo (`.env`, `docker compose`, carga de demonstração, integrador) está no [README da raiz](../../README.md).

```bash
docker compose up -d neo4j redis          # na raiz do repositório
set -a; source .env; set +a               # a API lê o ambiente, não o .env
mvn -pl apps/risk-api -am install -DskipTests  # 1x
mvn -pl apps/risk-api spring-boot:run
```

> A API lê `NEO4J_*` do **ambiente do processo**. Subir pela IDE sem definir essas variáveis faz o Neo4j recusar a conexão e os endpoints respondem `500`.

### Configuração

| Variável | Padrão | Uso |
|---|---|---|
| `NEO4J_URI` | `bolt://localhost:7687` | Endereço do Neo4j |
| `NEO4J_USER` | `neo4j` | Usuário do Neo4j |
| `NEO4J_PASSWORD` | (vazio) | Senha do Neo4j |
| `REDIS_URI` | `redis://localhost:6379` | Redis onde `transaction.decided` é publicado |
| `API_PORT` | `8080` | Porta HTTP |

Propriedades do `application.yml` ajustáveis por `-D` ou variável de ambiente do Spring:

| Propriedade | Padrão | Uso |
|---|---|---|
| `risco.tempo-limite-ms` | `300` | Tempo limite do motor; ao estourar, a resposta vem com `completa=false` e `REVISAR` |
| `risco.investigacao.tempo-limite-ciclos-s` | `10` | Tempo máximo da consulta de ciclos, aplicado pelo servidor Neo4j |

## Decisões publicadas

Depois de gravar a decisão no nó da transação, a API publica em `spd.neo.events` um evento `transaction.decided` (entidade `RiskDecision`, formato em [esquema-eventos.md](../../docs/esquema-eventos.md)). A publicação é assíncrona e não bloqueia a resposta: se o Redis estiver fora do ar, a falha vai para o log e o `evaluate` responde normalmente. O integrador resolve a transação pelo `id_mapping` e grava em `risk_decision`; as regras são ligadas pelo `code` em `risk_rule` (catálogo garantido pelo desktop ao abrir).

## Testes

```bash
mvn -pl apps/risk-api -am verify
```

Os testes de integração sobem um Neo4j em container (Testcontainers), então precisam do Docker; sem Docker aparecem como pulados.

| Teste | O que cobre |
|---|---|
| `RepositoriosNeo4jTest` | Repositórios Spring Data Neo4j (`@DataNeo4jTest`) e a gravação da decisão |
| `AvaliacaoControladorTest`, `InvestigacaoControladorTest` | Controllers com `MockMvc`, serviços e motor simulados: formato das respostas, validação, erros e a publicação do evento |
| `ConsultasGrafoNeo4jTest` | As consultas do motor sobre um grafo real |
| `InvestigacaoServicoTest`, `InvestigacaoTimeoutTest` | Consultas de investigação em cenários de demonstração e o tempo máximo da consulta de ciclos |
| `MapeamentoGrafoTest` | Mapeamento dos nós |
| `ApiIntegracaoTest` | Aplicação inteira contra um Neo4j: leituras, avaliação de ponta a ponta, publicação do evento e especificação OpenAPI com todos os endpoints |

## JavaDoc

```bash
mvn -pl apps/risk-api javadoc:javadoc    # saída em apps/risk-api/target/reports/apidocs
```

Todas as classes públicas e seus métodos públicos estão documentados, com `package-info.java` em cada pacote. O comando termina sem erros e com 4 avisos de "default constructor" (`RiskApiApplication` e três classes de configuração), que só se resolveriam declarando construtores.
