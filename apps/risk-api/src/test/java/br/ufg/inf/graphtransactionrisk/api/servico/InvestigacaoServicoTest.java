package br.ufg.inf.graphtransactionrisk.api.servico;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.Ciclo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaDoDispositivo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaLaranja;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.DispositivoCompartilhado;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.neo4j.test.autoconfigure.DataNeo4jTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

/**
 * Usa os mesmos cenários da massa de demonstração (docs/gerador-de-massa.md): dispositivos compartilhados,
 * um ciclo de 3 contas, um de 5 e uma conta-laranja, além de contas normais que não devem aparecer.
 */
@DataNeo4jTest
@Import(InvestigacaoServico.class)
// Sem transação de teste: a consulta de ciclos usa uma sessão própria do driver, que só vê dados confirmados.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers(disabledWithoutDocker = true)
class InvestigacaoServicoTest {

    @Container
    @ServiceConnection
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community").withoutAuthentication();

    private static final Instant AGORA = Instant.now();
    private static final Instant DESDE = AGORA.minus(Duration.ofDays(7));

    @Autowired
    private InvestigacaoServico servico;

    @Autowired
    private Neo4jClient neo4j;

    private int sequencia;

    @BeforeEach
    void cenario() {
        neo4j.query("MATCH (n) DETACH DELETE n").run();
        sequencia = 0;

        // Dispositivos compartilhados: 4 contas em um, 3 em outro, 1 em um terceiro (normal).
        for (String c : List.of("S1", "S2", "S3", "S4")) {
            uso(c, "dev-compartilhado-01");
        }
        for (String c : List.of("L1", "L2", "L3")) {
            uso(c, "dev-compartilhado-02");
        }
        uso("N1", "dev-normal");
        cliente("cli-s1", "Ana", "S1");

        // Ciclo de 3 contas (14.550) e de 5 contas (46.500).
        ciclo(List.of("C1", "C2", "C3"), 4850);
        ciclo(List.of("D1", "D2", "D3", "D4", "D5"), 9300);

        // Conta-laranja: 6 origens enviam 11.750; ela repassa 10.800 (92%) para a conta final.
        for (int i = 1; i <= 5; i++) {
            transferencia("O" + i, "LARANJA", 2000, 3600);
        }
        transferencia("O6", "LARANJA", 1750, 3600);
        transferencia("LARANJA", "FINAL", 10800, 1800);

        // Contas normais: cadeia sem ciclo e transferência antiga (fora da janela).
        transferencia("N1", "N2", 100, 600);
        transferencia("N2", "N3", 100, 500);
        neo4j.query("""
                        MERGE (o:Account {id:'ANTIGA1'}) MERGE (d:Account {id:'ANTIGA2'})
                        CREATE (o)-[:SENT]->(:Transaction {id:'antiga', amount: 50.0,
                               timestamp: datetime($ts)})-[:RECEIVED_BY]->(d)""")
                .bind(AGORA.minus(Duration.ofDays(30)).toString()).to("ts").run();
    }

    private void uso(String conta, String fingerprint) {
        neo4j.query("""
                        MERGE (a:Account {id: $conta, number: 'N-' + $conta})
                        MERGE (d:Device {fingerprint: $fp}) ON CREATE SET d.id = 'id-' + $fp
                        MERGE (a)-[:USES_DEVICE]->(d)""")
                .bindAll(Map.of("conta", conta, "fp", fingerprint)).run();
    }

    private void cliente(String id, String nome, String conta) {
        neo4j.query("MATCH (a:Account {id: $conta}) MERGE (c:Customer {id: $id, name: $nome}) MERGE (c)-[:OWNS]->(a)")
                .bindAll(Map.of("id", id, "nome", nome, "conta", conta)).run();
    }

    private void transferencia(String origem, String destino, double valor, long segundosAtras) {
        neo4j.query("""
                        MERGE (o:Account {id: $o}) MERGE (d:Account {id: $d})
                        CREATE (o)-[:SENT]->(:Transaction {id: $id, amount: $valor, timestamp: datetime($ts)})
                               -[:RECEIVED_BY]->(d)""")
                .bindAll(Map.of("o", origem, "d", destino, "id", "tx-" + (++sequencia), "valor", valor,
                        "ts", AGORA.minusSeconds(segundosAtras).toString()))
                .run();
    }

    private void ciclo(List<String> contas, double valor) {
        for (int i = 0; i < contas.size(); i++) {
            transferencia(contas.get(i), contas.get((i + 1) % contas.size()), valor, 3600 - i);
        }
    }

    @Test
    void listaDispositivosCompartilhadosDoMaisParaOMenos() {
        List<DispositivoCompartilhado> r = servico.dispositivosCompartilhados(2);

        assertEquals(List.of("dev-compartilhado-01", "dev-compartilhado-02"),
                r.stream().map(DispositivoCompartilhado::fingerprint).toList());
        assertEquals(4, r.get(0).qtdContas());
        assertEquals(3, r.get(1).qtdContas());
        assertTrue(r.get(0).contas().containsAll(List.of("S1", "S2", "S3", "S4")));
        assertEquals(1, servico.dispositivosCompartilhados(4).size(), "minContas filtra");
    }

    @Test
    void contasDoDispositivoTrazemOTitular() {
        List<ContaDoDispositivo> r = servico.contasDoDispositivo("dev-compartilhado-01");

        assertEquals(4, r.size());
        assertEquals("Ana", r.stream().filter(c -> c.conta().equals("S1")).findFirst().orElseThrow().titular());
        assertTrue(r.stream().filter(c -> !c.conta().equals("S1")).allMatch(c -> c.titular() == null));
        assertTrue(servico.contasDoDispositivo("inexistente").isEmpty());
    }

    @Test
    void dispositivoEsbocoSemFingerprintApareceComIdENaoQuebra() {
        // O integrador cria "esboços" só com o id quando account_device.linked chega antes de device.created.
        neo4j.query("""
                CREATE (d:Device {id: 'esboco-1'})
                WITH d
                UNWIND ['E1','E2'] AS c
                MERGE (a:Account {id: c}) MERGE (a)-[:USES_DEVICE]->(d)""").run();

        DispositivoCompartilhado esboco = servico.dispositivosCompartilhados(2).stream()
                .filter(d -> "esboco-1".equals(d.id())).findFirst().orElseThrow();

        assertEquals(null, esboco.fingerprint(), "sem fingerprint deve ser nulo, não a string \"null\"");
        assertEquals(2, esboco.qtdContas());
        assertEquals(2, servico.contasDoDispositivo("esboco-1").size(), "busca pelo id");
        assertEquals(4, servico.contasDoDispositivo("dev-compartilhado-01").size(), "busca pelo fingerprint");
        assertEquals("id-dev-compartilhado-01", servico.dispositivosCompartilhados(4).get(0).id());
    }

    @Test
    void encontraOsDoisCiclosCadaUmUmaVezOrdenadosPorValor() {
        List<Ciclo> r = servico.ciclos(DESDE, 3, 6, 50);

        assertEquals(2, r.size(), "um ciclo não pode aparecer uma vez por rotação");
        Ciclo cinco = r.get(0);
        assertEquals(5, cinco.qtdTransferencias());
        assertEquals(46500.0, cinco.valorTotal(), 0.001);
        assertEquals(List.of("D1", "D2", "D3", "D4", "D5", "D1"), cinco.contas());
        Ciclo tres = r.get(1);
        assertEquals(3, tres.qtdTransferencias());
        assertEquals(14550.0, tres.valorTotal(), 0.001);
        assertEquals(List.of("C1", "C2", "C3", "C1"), tres.contas());
    }

    @Test
    void ciclosRespeitamOsLimitesELimite() {
        assertEquals(1, servico.ciclos(DESDE, 3, 4, 50).size(), "só o de 3");
        assertEquals(1, servico.ciclos(DESDE, 5, 6, 50).size(), "só o de 5");
        assertEquals(1, servico.ciclos(DESDE, 3, 6, 1).size(), "limit");
        assertTrue(servico.ciclos(AGORA.plusSeconds(60), 3, 6, 50).isEmpty(), "janela no futuro");
    }

    @Test
    void encontraAContaLaranja() {
        List<ContaLaranja> r = servico.contasLaranja(DESDE, 5, 0.8);

        assertEquals(1, r.size());
        ContaLaranja laranja = r.get(0);
        assertEquals("LARANJA", laranja.conta());
        assertEquals(6, laranja.qtdOrigens());
        assertEquals(11750.0, laranja.totalEntrada(), 0.001);
        assertEquals(10800.0, laranja.totalSaida(), 0.001);
        assertEquals(10800.0 / 11750.0, laranja.razaoRepasse(), 0.0001);
    }

    @Test
    void contaLaranjaSomeComCriteriosMaisRigidos() {
        assertTrue(servico.contasLaranja(DESDE, 7, 0.8).isEmpty(), "origens insuficientes");
        assertTrue(servico.contasLaranja(DESDE, 5, 0.95).isEmpty(), "repasse abaixo da razão");
    }
}
