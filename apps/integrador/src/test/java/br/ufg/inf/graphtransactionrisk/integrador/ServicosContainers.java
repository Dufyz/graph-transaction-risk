package br.ufg.inf.graphtransactionrisk.integrador;

import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.neo4j.Neo4jContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PostgreSQL, Neo4j e Redis em containers (Testcontainers), com as mesmas imagens do
 * {@code docker-compose.yml}, compartilhados pelos testes de integração do integrador.
 *
 * <p>Os containers sobem uma única vez por JVM de teste, no primeiro uso, e são removidos pelo
 * Testcontainers ao final. Na partida, o PostgreSQL recebe o esquema de negócio
 * ({@code db/schema-negocio.sql}, gerado a partir das entidades do desktop) e o schema
 * {@code integracao}. Use {@link #limpar()} antes de cada teste para partir de bancos vazios.
 * {@link #pausarNeo4j()} e {@link #retomarNeo4j()} simulam o Neo4j fora do ar.
 *
 * <p>As classes de teste que usam este helper devem ter
 * {@code @Testcontainers(disabledWithoutDocker = true)}: sem Docker elas são ignoradas, e os
 * containers nunca são iniciados.
 */
public final class ServicosContainers {

    /** Caminho a partir da pasta do módulo, que é a pasta de trabalho dos testes no Maven. */
    private static final Path ESQUEMA_NEGOCIO = Path.of("..", "..", "db", "schema-negocio.sql");
    private static final String ESQUEMA_INTEGRACAO = "/db/schema-integracao.sql";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    private static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        NEO4J.start();
        REDIS.start();
        executarSql(lerArquivo(ESQUEMA_NEGOCIO));
        executarSql(lerRecurso(ESQUEMA_INTEGRACAO));
    }

    private ServicosContainers() {
    }

    /** Conexões dos containers, no mesmo formato da carga de demonstração e do integrador. */
    public static ConfiguracaoMassa config() {
        return new ConfiguracaoMassa(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(),
                NEO4J.getBoltUrl(), "neo4j", NEO4J.getAdminPassword());
    }

    /** URI do Redis, no formato aceito pelo Lettuce e pelo {@code PublicadorRedis}. */
    public static String redisUri() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    /** Abre uma conexão JDBC com o PostgreSQL do container. */
    public static Connection conectarPostgres() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    /** Abre um driver do Neo4j do container. Quem chama deve fechá-lo. */
    public static Driver driverNeo4j() {
        return GraphDatabase.driver(NEO4J.getBoltUrl(), AuthTokens.basic("neo4j", NEO4J.getAdminPassword()));
    }

    /**
     * Esvazia os dois bancos: todas as tabelas de negócio e do schema {@code integracao} (reiniciando
     * as sequências) e todos os nós do Neo4j. As restrições do Neo4j são mantidas.
     */
    public static void limpar() {
        executarSql("""
                TRUNCATE address, customer, account, device, account_device, card, merchant, "transaction",
                         risk_rule, risk_decision, risk_decision_rule,
                         integracao.id_mapping, integracao.processed_event, integracao.dead_letter
                RESTART IDENTITY CASCADE""");
        try (Driver driver = driverNeo4j(); Session sessao = driver.session()) {
            sessao.executeWrite(tx -> tx.run("MATCH (n) DETACH DELETE n").consume());
        }
    }

    /**
     * Congela o container do Neo4j ({@code docker pause}) sem mudar a porta mapeada: conexões novas
     * não completam o handshake Bolt. Sempre chame {@link #retomarNeo4j()} depois (em {@code finally}).
     */
    public static void pausarNeo4j() {
        NEO4J.getDockerClient().pauseContainerCmd(NEO4J.getContainerId()).exec();
    }

    /** Desfaz {@link #pausarNeo4j()}; não faz nada se o container não estiver pausado. */
    public static void retomarNeo4j() {
        Boolean pausado = NEO4J.getDockerClient().inspectContainerCmd(NEO4J.getContainerId()).exec()
                .getState().getPaused();
        if (Boolean.TRUE.equals(pausado)) {
            NEO4J.getDockerClient().unpauseContainerCmd(NEO4J.getContainerId()).exec();
        }
    }

    private static void executarSql(String sql) {
        try (Connection c = conectarPostgres(); Statement st = c.createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Falha ao executar SQL no PostgreSQL do container", e);
        }
    }

    private static String lerArquivo(Path arquivo) {
        try {
            return Files.readString(arquivo);
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler " + arquivo.toAbsolutePath(), e);
        }
    }

    private static String lerRecurso(String recurso) {
        try (InputStream in = ServicosContainers.class.getResourceAsStream(recurso)) {
            if (in == null) {
                throw new IllegalStateException("Recurso não encontrado: " + recurso);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
