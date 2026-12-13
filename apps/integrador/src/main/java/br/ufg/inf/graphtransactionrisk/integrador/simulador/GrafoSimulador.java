package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;

/**
 * Escritas do simulador no Neo4j: grava as transações de uma fase antes da medição (como o
 * integrador faria, seção 6.3 de docs/modelo-grafo.md) e remove as transações simuladas no fim.
 * As transações simuladas levam {@code simulado = true}, e só elas são removidas.
 */
public final class GrafoSimulador implements AutoCloseable {

    private static final int LOTE = 500;

    private static final String GRAVAR = """
            UNWIND $linhas AS l
            MATCH (o:Account {id: l.originId})
            MATCH (d:Account {id: l.destId})
            MERGE (t:Transaction {id: l.id})
            SET t.amount = toFloat(l.amount), t.currency = 'BRL', t.timestamp = datetime(l.timestamp),
                t.channel = l.channel, t.simulado = true
            MERGE (o)-[:SENT]->(t)
            MERGE (t)-[:RECEIVED_BY]->(d)""";

    private static final String REMOVER_LOTE = """
            MATCH (t:Transaction {simulado: true})
            WITH t LIMIT $lote
            DETACH DELETE t
            RETURN count(*) AS removidas""";

    private final Driver driver;

    /**
     * Conecta ao Neo4j e confere a conexão.
     *
     * @param uri     endereço Bolt
     * @param usuario usuário do Neo4j
     * @param senha   senha do Neo4j
     */
    public GrafoSimulador(String uri, String usuario, String senha) {
        this.driver = GraphDatabase.driver(uri, AuthTokens.basic(usuario, senha));
        driver.verifyConnectivity();
    }

    /**
     * Grava as transações (nó, {@code SENT} e {@code RECEIVED_BY}) em lotes.
     *
     * @param transacoes transações da fase
     */
    public void gravar(List<TransacaoSimulada> transacoes) {
        List<Map<String, Object>> linhas = new ArrayList<>(transacoes.size());
        for (TransacaoSimulada t : transacoes) {
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("id", t.id().toString());
            l.put("originId", t.origemId().toString());
            l.put("destId", t.destinoId().toString());
            l.put("amount", t.valor().toPlainString());
            l.put("timestamp", t.momento().toString());
            l.put("channel", t.canal());
            linhas.add(l);
        }
        try (Session sessao = driver.session()) {
            for (int i = 0; i < linhas.size(); i += LOTE) {
                List<Map<String, Object>> lote = linhas.subList(i, Math.min(linhas.size(), i + LOTE));
                sessao.executeWrite(tx -> tx.run(GRAVAR, Map.of("linhas", lote)).consume());
            }
        }
    }

    /**
     * Remove todas as transações simuladas (desta execução ou de anteriores).
     *
     * @return quantas foram removidas
     */
    public long removerSimuladas() {
        long total = 0;
        try (Session sessao = driver.session()) {
            while (true) {
                long removidas = sessao.executeWrite(
                        tx -> tx.run(REMOVER_LOTE, Map.of("lote", 5_000)).single().get("removidas").asLong());
                total += removidas;
                if (removidas == 0) {
                    return total;
                }
            }
        }
    }

    /**
     * Quantos nós de cada rótulo o grafo tem, para registrar o tamanho no relatório.
     *
     * @return contagem por rótulo ({@code Customer}, {@code Account}, {@code Device},
     *         {@code Transaction}) e de relacionamentos
     */
    public Map<String, Long> tamanho() {
        Map<String, Long> contagem = new LinkedHashMap<>();
        try (Session sessao = driver.session()) {
            for (String rotulo : List.of("Customer", "Account", "Device", "Transaction")) {
                contagem.put(rotulo, sessao.run("MATCH (n:" + rotulo + ") RETURN count(n) AS n").single().get("n").asLong());
            }
            contagem.put("relacionamentos", sessao.run("MATCH ()-[r]->() RETURN count(r) AS n").single().get("n").asLong());
        }
        return contagem;
    }

    @Override
    public void close() {
        driver.close();
    }
}
