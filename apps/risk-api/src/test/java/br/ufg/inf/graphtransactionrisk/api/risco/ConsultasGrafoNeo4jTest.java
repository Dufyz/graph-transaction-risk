package br.ufg.inf.graphtransactionrisk.api.risco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.neo4j.test.autoconfigure.DataNeo4jTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

@DataNeo4jTest
@Import(ConsultasGrafoNeo4j.class)
@Testcontainers(disabledWithoutDocker = true)
class ConsultasGrafoNeo4jTest {

    @Container
    @ServiceConnection
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community").withoutAuthentication();

    private static final Instant AGORA = Instant.parse("2026-12-01T12:00:00Z");

    @Autowired
    private ConsultasGrafoNeo4j consultas;

    @Autowired
    private Neo4jClient neo4j;

    @BeforeEach
    void limpar() {
        neo4j.query("MATCH (n) DETACH DELETE n").run();
    }

    private void transferencia(String id, String origem, String destino, Instant momento) {
        neo4j.query("""
                        MERGE (o:Account {id: $o}) MERGE (d:Account {id: $d})
                        CREATE (o)-[:SENT]->(t:Transaction {id: $id, amount: 10.0, timestamp: datetime($ts)})
                               -[:RECEIVED_BY]->(d)""")
                .bindAll(java.util.Map.of("o", origem, "d", destino, "id", id, "ts", momento.toString()))
                .run();
    }

    private void usoDispositivo(String conta, String dispositivo, Instant primeiroUso) {
        neo4j.query("""
                        MERGE (a:Account {id: $a}) MERGE (d:Device {id: $d})
                        MERGE (a)-[u:USES_DEVICE]->(d) SET u.firstSeen = datetime($ts)""")
                .bindAll(java.util.Map.of("a", conta, "d", dispositivo, "ts", primeiroUso.toString()))
                .run();
    }

    @Test
    void contaTransacoesNaJanelaSemAPropriaTransacao() {
        transferencia("t1", "A", "B", AGORA.minusSeconds(600));
        transferencia("t2", "A", "C", AGORA.minusSeconds(60));
        transferencia("antiga", "A", "B", AGORA.minusSeconds(7200));
        transferencia("atual", "A", "B", AGORA);
        transferencia("outra", "X", "B", AGORA.minusSeconds(60));

        assertEquals(2, consultas.transacoesEnviadas("A", AGORA.minusSeconds(3600), AGORA));
        assertEquals(0, consultas.transacoesEnviadas("inexistente", AGORA.minusSeconds(3600), AGORA));
    }

    @Test
    void primeiroUsoDeDispositivo() {
        Instant uso = AGORA.minusSeconds(3600);
        usoDispositivo("A", "D1", uso);

        assertEquals(uso, consultas.primeiroUsoDispositivo("A", "D1").orElseThrow());
        assertTrue(consultas.primeiroUsoDispositivo("A", "D2").isEmpty());
    }

    @Test
    void contaOutrasContasNoMesmoDispositivo() {
        usoDispositivo("A", "D1", AGORA);
        usoDispositivo("B", "D1", AGORA);
        usoDispositivo("C", "D1", AGORA);
        usoDispositivo("A", "D2", AGORA);

        assertEquals(2, consultas.outrasContasNoDispositivo("A", "D1"));
        assertEquals(0, consultas.outrasContasNoDispositivo("A", "D2"));
    }

    @Test
    void encontraCaminhoDeVoltaDentroDosLimites() {
        transferencia("t1", "B", "C", AGORA.minusSeconds(100));
        transferencia("t2", "C", "A", AGORA.minusSeconds(50));
        Instant desde = AGORA.minus(java.time.Duration.ofDays(7));

        assertTrue(consultas.existeCaminho("B", "A", desde, 2, 4));
        assertFalse(consultas.existeCaminho("B", "A", desde, 3, 4), "mínimo maior que o caminho");
        assertFalse(consultas.existeCaminho("B", "A", desde, 1, 1), "máximo menor que o caminho");
        assertFalse(consultas.existeCaminho("B", "A", AGORA.minusSeconds(10), 2, 4), "fora da janela");
        assertFalse(consultas.existeCaminho("A", "B", desde, 2, 4), "sentido contrário");
    }
}
