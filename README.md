# Graph Transaction Risk

Real-time risk assessment for financial transactions, backed by a **graph database**. A desktop back office registers customers, accounts, devices and transactions in **PostgreSQL**; an integration service replicates them into **Neo4j**; and a REST API scores each transaction against rules that run over the graph, answering *approve*, *review* or *block* within a time limit. The API also exposes fraud investigation queries: shared devices, transfer cycles and mule accounts.

Developed for the *Software para Persistência de Dados* (Data Persistence Software) course of the Software Engineering program at the Instituto de Informática, Universidade Federal de Goiás (UFG).

> Source code, code comments and the documents under [`docs/`](docs) are written in Portuguese.

## Why a graph

Payment fraud often does not show in a single transaction but in the relationships around it: one device operating several accounts, money that leaves an account and returns through others, accounts that receive from many sources and forward almost everything. In a relational model each hop is another join; in a graph it is a path pattern. The project therefore uses **polyglot persistence**: PostgreSQL remains the source of truth, and Neo4j holds the relationships used for scoring and investigation.

## Architecture

```mermaid
flowchart LR
    analyst([Analyst])
    client([API client])

    subgraph desktop["backoffice-desktop (JavaFX + JPA)"]
        ui["CRUD, review queue,<br/>investigation"]
    end

    subgraph api["risk-api (Spring Boot)"]
        rest["REST controllers"]
        engine["risk-engine<br/>rules and score"]
    end

    subgraph integrator["integrador (Apache Camel)"]
        routes["Idempotent receiver,<br/>ID mapping, translators"]
    end

    pg[("PostgreSQL")]
    neo[("Neo4j")]
    redis{{"Redis Pub/Sub"}}

    analyst --> ui
    ui --> pg
    ui -- "spd.pg.events" --> redis
    ui -- "investigation" --> rest
    client -- "evaluate and query" --> rest
    rest --> engine
    rest --> neo
    rest -- "spd.neo.events" --> redis
    redis --> routes
    routes --> neo
    routes --> pg
    routes -. "spd.dlq" .-> redis
```

## Highlights

- **Explainable decisions.** Five weighted rules (high amount, velocity, new device, shared device, transfer cycle) produce a 0–100 score, and every decision lists the rules that fired. See [`docs/regras-risco.md`](docs/regras-risco.md).
- **Time-boxed evaluation.** Rules run in parallel with a 300 ms limit. An incomplete evaluation is never approved automatically; it goes to manual review.
- **Two-way synchronization without echo.** Registrations flow from PostgreSQL to the graph, and risk decisions flow back.
- **Failure handling.** Idempotent consumption, a canonical model, ID mapping, out-of-order protection, retry with backoff and a persistent dead-letter queue with reprocessing.
- **Tests.** Unit tests plus integration tests that run real PostgreSQL, Neo4j and Redis with Testcontainers.

## Tech stack

Java 25 · Maven (multi-module) · JavaFX · Jakarta Persistence with Hibernate · Spring Boot and Spring Data Neo4j · Apache Camel · PostgreSQL 17 · Neo4j 5 (APOC, GDS) · Redis 7 · Docker Compose · JUnit 5, Testcontainers, JaCoCo · GitHub Actions

## Getting started

Requirements: **JDK 25+**, **Maven 3.9+**, and **Docker** with Compose. Default ports: `5432`, `7474`, `7687`, `6379` and `8080`.

Run every command from the repository root.

### 1. Configure the environment

```bash
cp .env.example .env
```

Set `POSTGRES_PASSWORD` and `NEO4J_PASSWORD` (at least 8 characters).

### 2. Start the databases and Redis

```bash
docker compose up -d
docker compose ps        # wait until the three services are healthy
```

### 3. Build the modules

```bash
mvn install -DskipTests
```

### 4. Create the tables

Open the desktop app once: it creates the PostgreSQL tables and inserts the risk rule catalog. Then close the window.

```bash
mvn -pl apps/backoffice-desktop -am javafx:run
```

### 5. Load demo data

Writes normal accounts and fraud scenarios into both databases. Safe to run again.

```bash
mvn -pl apps/integrador exec:java@carga-demo
```

### 6. Run the integration service (second terminal)

```bash
mvn -pl apps/integrador exec:java@integrador
```

### 7. Run the API (third terminal)

The API reads its settings from the environment, not from `.env`, so export the file first.

```bash
set -a; source .env; set +a
mvn -pl apps/risk-api spring-boot:run
```

### 8. Use the system

| What | Where |
|---|---|
| Swagger UI | <http://localhost:8080/swagger-ui/index.html> |
| Graph transactions | <http://localhost:8080/transactions> |
| Neo4j Browser | <http://localhost:7474> |
| Desktop app | `mvn -pl apps/backoffice-desktop -am javafx:run` |

To evaluate a demo transaction, take its `id`, accounts and amount from `GET /transactions/{id}` and send them to `POST /transactions/evaluate` (see the [API README](apps/risk-api/README.md)). The decision is returned, stored in the graph and replicated to PostgreSQL:

```bash
docker compose exec postgres psql -U risco -d risco -c "select * from risk_decision order by evaluated_at desc limit 5"
```

Stop with `Ctrl+C` and `docker compose down` (add `-v` to erase the data).

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| The integration service reports `Failed to establish connection with the server` | Neo4j is still starting. Wait for `healthy` and retry. |
| Every API endpoint returns `500` | `NEO4J_PASSWORD` is missing from the environment. Export `.env` as in step 7. |
| `Port 8080 was already in use` | Set another port with `API_PORT`, and point `API_URL` to it. |
| `GET /transactions` returns an empty list | Demo data was not loaded (step 5). |
| `mvn` rejects the Java or Maven version | Java 25+ and Maven 3.9+ are required. |

## Tests

```bash
mvn verify
```

Integration tests start their own containers, so they only need Docker running. Without Docker they are skipped.

The PostgreSQL containers load [`db/schema-negocio.sql`](db/schema-negocio.sql), generated from the desktop JPA entities. `EsquemaSqlTest` fails if they diverge; after changing an entity, regenerate the file:

```bash
mvn -pl apps/backoffice-desktop -am test -Dtest=EsquemaSqlTest -Dsurefire.failIfNoSpecifiedTests=false -Desquema.atualizar=true
```

## Repository layout

| Path | Contents |
|---|---|
| [`apps/backoffice-desktop/`](apps/backoffice-desktop/README.md) | Desktop CRUD, review queue and investigation screen |
| [`apps/risk-api/`](apps/risk-api/README.md) | REST API for evaluation and investigation |
| [`apps/integrador/`](apps/integrador/README.md) | PostgreSQL and Neo4j synchronization, demo data, latency simulator |
| [`libs/risk-engine/`](libs/risk-engine/README.md) | Risk rules, score and decision |
| [`libs/common/`](libs/common/README.md) | Event contracts and Redis publisher |
| `db/` | Relational schema |

## Documentation

- **Modeling:** [graph model](docs/modelo-grafo.md), [canonical model](docs/modelo-canonico.md), [ID mapping](docs/mapeamento-ids.md), [event schema](docs/esquema-eventos.md), [risk rules](docs/regras-risco.md), [diagrams](docs/diagramas)
- **Integration and operation:** [API to PostgreSQL synchronization](docs/sincronizacao-api-postgres.md), [failure handling](docs/tratamento-falhas.md), [latency measurement](docs/latencia.md), [demo data generator](docs/gerador-de-massa.md)
- **Tests:** [common](docs/testes-common.md), [risk-engine](docs/testes-risk-engine.md)

## Known limitations

- Redis Pub/Sub does not store messages: events published while a consumer is down are lost.
- The API does not register customers, accounts, devices or transactions; registration happens in the desktop app.
- There is no authentication on the API. The project is meant to run locally.
