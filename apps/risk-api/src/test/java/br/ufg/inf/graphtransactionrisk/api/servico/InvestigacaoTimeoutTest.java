package br.ufg.inf.graphtransactionrisk.api.servico;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.neo4j.test.autoconfigure.DataNeo4jTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

/** Grafo denso (150 contas, 10 saídas cada): a busca de ciclos até 6 transferências leva dezenas de segundos. */
@DataNeo4jTest(properties = "risco.investigacao.tempo-limite-ciclos-s=1")
@Import(InvestigacaoServico.class)
// Sem transação de teste: a consulta de ciclos usa uma sessão própria do driver, que só vê dados confirmados.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers(disabledWithoutDocker = true)
class InvestigacaoTimeoutTest {

    @Container
    @ServiceConnection
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community").withoutAuthentication();

    @Autowired
    private InvestigacaoServico servico;

    @Autowired
    private Neo4jClient neo4j;

    @Test
    void interrompeAConsultaDeCiclosQueExcedeOTempoMaximo() {
        neo4j.query("MATCH (n) DETACH DELETE n").run();
        neo4j.query("UNWIND range(1,150) AS i CREATE (:Account {id: 'A' + right('000'+toString(i),3)})").run();
        neo4j.query("""
                MATCH (a:Account) WITH a, toInteger(substring(a.id,1)) AS i UNWIND range(1,10) AS k
                WITH a, i, k, ((i*7 + k*13 + k*k) % 150) + 1 AS j WHERE j <> i
                MATCH (b:Account {id: 'A' + right('000'+toString(j),3)})
                CREATE (a)-[:SENT]->(:Transaction {id: a.id+'-'+b.id+'-'+toString(k), amount: 100.0,
                        timestamp: datetime()})-[:RECEIVED_BY]->(b)""").run();
        Instant desde = Instant.now().minus(Duration.ofDays(7));

        long inicio = System.nanoTime();
        assertThrows(ConsultaDemoradaException.class, () -> servico.ciclos(desde, 3, 6, 50));
        long segundos = Duration.ofNanos(System.nanoTime() - inicio).toSeconds();

        assertTrue(segundos < 15, "deveria ser interrompida perto do limite de 1 s, levou " + segundos + " s");
    }
}
