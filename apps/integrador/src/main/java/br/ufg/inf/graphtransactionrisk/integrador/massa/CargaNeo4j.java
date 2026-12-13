package br.ufg.inf.graphtransactionrisk.integrador.massa;

import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Cliente;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Conta;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Dispositivo;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Transacao;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Uso;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;

/**
 * Carga no Neo4j com as escritas idempotentes (MERGE) de docs/modelo-grafo.md, seção 6, em lotes.
 * Antes de carregar, remove os nós de uma carga anterior (pelo ID canônico), então rodar de novo
 * não duplica nada.
 */
final class CargaNeo4j {

    private static final int LOTE = 200;

    private static final List<String> RESTRICOES = List.of(
            "CREATE CONSTRAINT customer_id IF NOT EXISTS FOR (n:Customer) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT account_id IF NOT EXISTS FOR (n:Account) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT device_id IF NOT EXISTS FOR (n:Device) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT tx_id IF NOT EXISTS FOR (n:Transaction) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT device_fingerprint IF NOT EXISTS FOR (n:Device) REQUIRE n.fingerprint IS UNIQUE",
            "CREATE INDEX tx_timestamp IF NOT EXISTS FOR (n:Transaction) ON (n.timestamp)",
            "CREATE INDEX account_pgid IF NOT EXISTS FOR (n:Account) ON (n.pgId)");

    private static final String CLIENTES = """
            UNWIND $linhas AS l
            MERGE (c:Customer {id: l.id})
            SET c.pgId = l.pgId, c.name = l.name, c.document = l.document,
                c.createdAt = datetime(l.createdAt)""";

    private static final String CONTAS = """
            UNWIND $linhas AS l
            MERGE (a:Account {id: l.id})
            SET a.pgId = l.pgId, a.number = l.number, a.status = l.status,
                a.openedAt = datetime(l.openedAt)
            WITH a, l
            MERGE (c:Customer {id: l.customerId})
            MERGE (c)-[:OWNS]->(a)""";

    private static final String DISPOSITIVOS = """
            UNWIND $linhas AS l
            MERGE (d:Device {fingerprint: l.fingerprint})
              ON CREATE SET d.id = l.id, d.firstSeenAt = datetime(l.firstSeenAt)
            SET d.pgId = l.pgId, d.os = l.os""";

    private static final String USOS = """
            UNWIND $linhas AS l
            MATCH (a:Account {id: l.accountId})
            MATCH (d:Device {id: l.deviceId})
            MERGE (a)-[u:USES_DEVICE]->(d)
              ON CREATE SET u.firstSeen = datetime(l.firstSeen)
            SET u.lastSeen = datetime(l.lastSeen)""";

    private static final String TRANSACOES = """
            UNWIND $linhas AS l
            MERGE (t:Transaction {id: l.id})
            SET t.pgId = l.pgId, t.amount = toFloat(l.amount), t.currency = l.currency,
                t.timestamp = datetime(l.timestamp), t.channel = l.channel,
                t.score = l.score, t.decision = l.decision, t.evaluatedAt = datetime(l.evaluatedAt)
            WITH t, l
            MERGE (o:Account {id: l.originId})
            MERGE (d:Account {id: l.destId})
            MERGE (o)-[:SENT]->(t)
            MERGE (t)-[:RECEIVED_BY]->(d)""";

    private CargaNeo4j() {
    }

    static void carregar(ConfiguracaoMassa config, DadosMassa dados, Map<String, Long> pg) {
        try (Driver driver = GraphDatabase.driver(config.neo4jUri(),
                AuthTokens.basic(config.neo4jUsuario(), config.neo4jSenha()));
             Session sessao = driver.session()) {
            driver.verifyConnectivity();
            RESTRICOES.forEach(c -> sessao.run(c).consume());
            limpar(sessao, dados);

            List<Map<String, Object>> clientes = new ArrayList<>();
            for (Cliente c : dados.clientes()) {
                clientes.add(linha("id", c.id().toString(), "pgId", pg.get(c.chave()), "name", c.nome(),
                        "document", c.documento(), "createdAt", c.criadoEm().toString()));
            }
            escrever(sessao, CLIENTES, clientes);

            List<Map<String, Object>> contas = new ArrayList<>();
            for (Conta c : dados.contas()) {
                contas.add(linha("id", c.id().toString(), "pgId", pg.get(c.chave()), "number", c.numero(),
                        "status", c.status(), "openedAt", c.abertaEm().toString(),
                        "customerId", DadosMassa.idCanonico(c.clienteChave()).toString()));
            }
            escrever(sessao, CONTAS, contas);

            List<Map<String, Object>> dispositivos = new ArrayList<>();
            for (Dispositivo d : dados.dispositivos()) {
                dispositivos.add(linha("id", d.id().toString(), "pgId", pg.get(d.chave()),
                        "fingerprint", d.fingerprint(), "os", d.os(), "firstSeenAt", d.primeiraVezEm().toString()));
            }
            escrever(sessao, DISPOSITIVOS, dispositivos);

            List<Map<String, Object>> usos = new ArrayList<>();
            for (Uso u : dados.usos()) {
                usos.add(linha("accountId", DadosMassa.idCanonico(u.contaChave()).toString(),
                        "deviceId", DadosMassa.idCanonico(u.dispositivoChave()).toString(),
                        "firstSeen", u.primeiroUso().toString(), "lastSeen", u.ultimoUso().toString()));
            }
            escrever(sessao, USOS, usos);

            List<Map<String, Object>> transacoes = new ArrayList<>();
            for (Transacao t : dados.transacoes()) {
                transacoes.add(linha("id", t.id().toString(), "pgId", pg.get(t.chave()),
                        "amount", t.valor().toPlainString(), "currency", "BRL",
                        "timestamp", t.momento().toString(), "channel", t.canal(),
                        "score", t.score(), "decision", t.decisao(),
                        "evaluatedAt", DadosMassa.avaliadaEm(t).toString(),
                        "originId", DadosMassa.idCanonico(t.origemChave()).toString(),
                        "destId", DadosMassa.idCanonico(t.destinoChave()).toString()));
            }
            escrever(sessao, TRANSACOES, transacoes);
        }
    }

    private static void limpar(Session sessao, DadosMassa dados) {
        List<String> ids = dados.todosOsIds().stream().map(UUID::toString).toList();
        for (int i = 0; i < ids.size(); i += 500) {
            List<String> lote = ids.subList(i, Math.min(ids.size(), i + 500));
            sessao.executeWrite(tx -> {
                tx.run("MATCH (n) WHERE n.id IN $ids DETACH DELETE n", Map.of("ids", lote)).consume();
                return null;
            });
        }
    }

    private static void escrever(Session sessao, String cypher, List<Map<String, Object>> linhas) {
        for (int i = 0; i < linhas.size(); i += LOTE) {
            List<Map<String, Object>> lote = linhas.subList(i, Math.min(linhas.size(), i + LOTE));
            sessao.executeWrite(tx -> {
                tx.run(cypher, Map.of("linhas", lote)).consume();
                return null;
            });
        }
    }

    private static Map<String, Object> linha(Object... paresChaveValor) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        for (int i = 0; i < paresChaveValor.length; i += 2) {
            mapa.put((String) paresChaveValor[i], paresChaveValor[i + 1]);
        }
        return mapa;
    }
}
