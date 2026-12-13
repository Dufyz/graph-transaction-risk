package br.ufg.inf.graphtransactionrisk.integrador.massa;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.ufg.inf.graphtransactionrisk.integrador.ServicosContainers;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Teste de integração com PostgreSQL e Neo4j em containers ({@link ServicosContainers}), partindo de
 * bancos vazios com o esquema de negócio já criado. Sem Docker, o teste é ignorado.
 */
@Testcontainers(disabledWithoutDocker = true)
class CargaDemoIntegracaoTest {

    @BeforeEach
    void bancosVazios() {
        ServicosContainers.limpar();
    }

    @Test
    void carregar_duas_vezes_nao_duplica_dados() throws Exception {
        ConfiguracaoMassa config = ServicosContainers.config();
        DadosMassa dados = GeradorMassa.gerar(GeradorMassa.SEMENTE_PADRAO, Instant.now().truncatedTo(ChronoUnit.SECONDS));
        List<String> ids = dados.todosOsIds().stream().map(Object::toString).toList();

        CargaDemo.executar(config, dados);
        CargaDemo.executar(config, dados);

        try (Connection pg = DriverManager.getConnection(config.pgUrl(), config.pgUsuario(), config.pgSenha());
             Statement st = pg.createStatement()) {
            assertEquals(dados.contas().size(), contar(st, "SELECT count(*) FROM account WHERE number LIKE 'DEMO-%'"));
            assertEquals(dados.transacoes().size(), contar(st,
                    "SELECT count(*) FROM \"transaction\" t JOIN account a ON a.id = t.origin_account_id "
                            + "WHERE a.number LIKE 'DEMO-%'"));
            assertEquals(dados.transacoes().size(), contar(st,
                    "SELECT count(*) FROM risk_decision d JOIN \"transaction\" t ON t.id = d.transaction_id "
                            + "JOIN account a ON a.id = t.origin_account_id WHERE a.number LIKE 'DEMO-%'"));
        }

        try (Connection pg = DriverManager.getConnection(config.pgUrl(), config.pgUsuario(), config.pgSenha());
             PreparedStatement ps = pg.prepareStatement(
                     "SELECT count(*) FROM integracao.id_mapping WHERE canonical_id = ANY(?)")) {
            ps.setArray(1, pg.createArrayOf("uuid", dados.todosOsIds().toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(dados.todosOsIds().size(), rs.getLong(1));
            }
        }

        try (Driver driver = GraphDatabase.driver(config.neo4jUri(),
                AuthTokens.basic(config.neo4jUsuario(), config.neo4jSenha()));
             Session sessao = driver.session()) {
            assertEquals(dados.contas().size(), contarNeo4j(sessao, "MATCH (n:Account) WHERE n.id IN $ids RETURN count(n)", ids));
            assertEquals(dados.transacoes().size(), contarNeo4j(sessao, "MATCH (n:Transaction) WHERE n.id IN $ids RETURN count(n)", ids));
            assertEquals(dados.transacoes().size(), contarNeo4j(sessao,
                    "MATCH (:Account)-[r:SENT]->(t:Transaction) WHERE t.id IN $ids RETURN count(r)", ids));
            assertEquals(dados.usos().size(), contarNeo4j(sessao,
                    "MATCH (a:Account)-[r:USES_DEVICE]->(:Device) WHERE a.id IN $ids RETURN count(r)", ids));
        }
    }

    private static long contar(Statement st, String sql) throws Exception {
        try (ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long contarNeo4j(Session sessao, String cypher, List<String> ids) {
        return sessao.run(cypher, Map.of("ids", ids)).single().get(0).asLong();
    }
}
