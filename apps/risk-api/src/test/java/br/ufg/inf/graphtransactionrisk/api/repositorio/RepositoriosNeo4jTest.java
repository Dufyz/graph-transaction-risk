package br.ufg.inf.graphtransactionrisk.api.repositorio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.api.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.api.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.api.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.api.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.api.modelo.StatusConta;
import br.ufg.inf.graphtransactionrisk.api.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.api.modelo.UsoDispositivo;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.neo4j.test.autoconfigure.DataNeo4jTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

@DataNeo4jTest
@Testcontainers(disabledWithoutDocker = true)
class RepositoriosNeo4jTest {

    @Container
    @ServiceConnection
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community").withoutAuthentication();

    private static final Instant MOMENTO = Instant.parse("2026-11-27T14:00:00Z");

    @Autowired
    private ClienteRepositorio clientes;

    @Autowired
    private ContaRepositorio contas;

    @Autowired
    private DispositivoRepositorio dispositivos;

    @Autowired
    private TransacaoRepositorio transacoes;

    @Autowired
    private Neo4jClient neo4j;

    private Conta conta(String id, String numero) {
        Conta conta = new Conta(id);
        conta.setNumber(numero);
        conta.setStatus(StatusConta.ATIVA);
        conta.setOpenedAt(MOMENTO);
        return conta;
    }

    private long contar(String cypher, Map<String, Object> parametros) {
        return neo4j.query(cypher).bindAll(parametros).fetchAs(Long.class).one().orElseThrow();
    }

    @Test
    void gravaClienteComContasPeloRelacionamentoOwns() {
        Cliente cliente = new Cliente("c-1");
        cliente.setPgId(7L);
        cliente.setName("Maria");
        cliente.setDocument("123.456.789-00");
        cliente.setCreatedAt(MOMENTO);
        cliente.getContas().add(conta("a-1", "0001"));
        clientes.save(cliente);

        Cliente lido = clientes.findByPgId(7L).orElseThrow();

        assertEquals("Maria", lido.getName());
        assertEquals(MOMENTO, lido.getCreatedAt());
        assertEquals("0001", lido.getContas().getFirst().getNumber());
        assertEquals(1, contar("MATCH (:Customer {id: 'c-1'})-[:OWNS]->(:Account {id: 'a-1'}) RETURN count(*)",
                Map.of()));
    }

    @Test
    void gravaUsoDeDispositivoComPrimeiroEUltimoUso() {
        Dispositivo dispositivo = new Dispositivo("d-1");
        dispositivo.setFingerprint("fp-1");
        dispositivo.setFirstSeenAt(MOMENTO);
        Conta conta = conta("a-2", "0002");
        conta.getDispositivos().add(new UsoDispositivo(dispositivo, MOMENTO, MOMENTO.plusSeconds(3600)));
        contas.save(conta);

        Conta lida = contas.findByNumber("0002").orElseThrow();
        UsoDispositivo uso = lida.getDispositivos().getFirst();

        assertEquals("fp-1", uso.getDispositivo().getFingerprint());
        assertEquals(MOMENTO, uso.getFirstSeen());
        assertEquals(MOMENTO.plusSeconds(3600), uso.getLastSeen());
        assertTrue(dispositivos.findByFingerprint("fp-1").isPresent());
    }

    @Test
    void transacaoLigaOrigemEDestinoComSentEReceivedBy() {
        Transacao transacao = new Transacao("t-1");
        transacao.setPgId(99L);
        transacao.setAmount(1500.0);
        transacao.setCurrency("BRL");
        transacao.setTimestamp(MOMENTO);
        transacao.setChannel("app");
        transacao.setOrigem(conta("a-3", "0003"));
        transacao.setDestino(conta("a-4", "0004"));
        transacoes.save(transacao);

        Transacao lida = transacoes.findByPgId(99L).orElseThrow();

        assertEquals("0003", lida.getOrigem().getNumber());
        assertEquals("0004", lida.getDestino().getNumber());
        assertEquals(1500.0, lida.getAmount());
        assertEquals(1, contar("""
                MATCH (:Account {id: 'a-3'})-[:SENT]->(:Transaction {id: 't-1'})-[:RECEIVED_BY]->(:Account {id: 'a-4'})
                RETURN count(*)""", Map.of()));
    }

    @Test
    void leNoGravadoPeloUpsertDoIntegrador() {
        neo4j.query("""
                MERGE (t:Transaction {id: $id})
                SET t.pgId = $pgId, t.amount = toFloat($amount), t.currency = 'BRL',
                    t.timestamp = datetime($timestamp), t.channel = 'web'
                WITH t
                MERGE (o:Account {id: $originId})
                MERGE (d:Account {id: $destId})
                MERGE (o)-[:SENT]->(t)
                MERGE (t)-[:RECEIVED_BY]->(d)""")
                .bindAll(Map.of("id", "t-2", "pgId", 100L, "amount", "250.75", "timestamp", "2026-11-27T14:00:00Z",
                        "originId", "a-5", "destId", "a-6"))
                .run();

        Transacao lida = transacoes.findById("t-2").orElseThrow();

        assertEquals(250.75, lida.getAmount());
        assertEquals(MOMENTO, lida.getTimestamp());
        assertEquals("a-5", lida.getOrigem().getId());
        assertEquals("a-6", lida.getDestino().getId());
    }

    @Test
    void gravarDecisaoGravaEmTransacaoExistente() {
        transacoes.save(new Transacao("t-3"));

        Optional<String> id = transacoes.gravarDecisao("t-3", 70, Decisao.BLOQUEAR);

        Transacao lida = transacoes.findById("t-3").orElseThrow();
        assertEquals("t-3", id.orElseThrow());
        assertEquals(70, lida.getScore());
        assertEquals(Decisao.BLOQUEAR, lida.getDecision());
        assertNotNull(lida.getEvaluatedAt());
    }

    @Test
    void gravarDecisaoNaoCriaTransacaoInexistente() {
        assertTrue(transacoes.gravarDecisao("nao-existe", 70, Decisao.BLOQUEAR).isEmpty());
        assertTrue(transacoes.findById("nao-existe").isEmpty(), "não pode criar nó solto");
    }

    @Test
    void gravarDecisaoPreservaOsDadosEOsRelacionamentosDaTransacao() {
        Transacao transacao = new Transacao("t-4");
        transacao.setAmount(10.0);
        transacao.setOrigem(conta("a-7", "0007"));
        transacao.setDestino(conta("a-8", "0008"));
        transacoes.save(transacao);

        transacoes.gravarDecisao("t-4", 30, Decisao.APROVAR);

        Transacao lida = transacoes.findById("t-4").orElseThrow();
        assertEquals(10.0, lida.getAmount());
        assertEquals(Decisao.APROVAR, lida.getDecision());
        assertEquals("0007", lida.getOrigem().getNumber());
        assertEquals("0008", lida.getDestino().getNumber());
    }
}
