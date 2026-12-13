package br.ufg.inf.graphtransactionrisk.integrador.neo4j;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;

/**
 * Executa os comandos de um evento no Neo4j em uma única transação ({@code executeWrite}): ou
 * todos são aplicados, ou nenhum. O driver faz novas tentativas só para erros transitórios do
 * próprio Neo4j; o retry do evento e a dead-letter ficam na rota (docs/tratamento-falhas.md).
 *
 * <p>O integrador usa {@link #configuracaoIntegrador(Duration, Duration)}: com os padrões do driver,
 * cada escrita com o Neo4j fora do ar insistiria por até 30 s ({@code maxTransactionRetryTime}),
 * multiplicando o tempo de retry da rota, que bloqueia a thread de entrega.
 */
public class EscritorNeo4j implements AutoCloseable {

    /** Restrições e índices de docs/modelo-grafo.md, seção 5 (as mesmas da carga de demonstração). */
    static final List<String> RESTRICOES = List.of(
            "CREATE CONSTRAINT customer_id IF NOT EXISTS FOR (n:Customer) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT account_id IF NOT EXISTS FOR (n:Account) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT device_id IF NOT EXISTS FOR (n:Device) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT tx_id IF NOT EXISTS FOR (n:Transaction) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT device_fingerprint IF NOT EXISTS FOR (n:Device) REQUIRE n.fingerprint IS UNIQUE",
            "CREATE INDEX tx_timestamp IF NOT EXISTS FOR (n:Transaction) ON (n.timestamp)",
            "CREATE INDEX account_pgid IF NOT EXISTS FOR (n:Account) ON (n.pgId)");

    /** Rótulos dos nós que têm {@code pgId} (AccountDevice é relacionamento, não nó). */
    static final Set<String> ROTULOS_COM_PGID = Set.of("Customer", "Account", "Device", "Transaction");

    private final Driver driver;

    /**
     * Escritor com a configuração padrão do driver. O driver não conecta aqui; use {@link #preparar()}.
     *
     * @param uri     endereço Bolt (ex.: {@code bolt://localhost:7687})
     * @param usuario usuário do Neo4j
     * @param senha   senha do Neo4j
     */
    public EscritorNeo4j(String uri, String usuario, String senha) {
        this(GraphDatabase.driver(uri, AuthTokens.basic(usuario, senha)));
    }

    /**
     * Com configuração própria do driver, por exemplo {@link #configuracaoIntegrador(Duration, Duration)}.
     *
     * @param uri     endereço Bolt
     * @param usuario usuário do Neo4j
     * @param senha   senha do Neo4j
     * @param config  configuração do driver
     */
    public EscritorNeo4j(String uri, String usuario, String senha, Config config) {
        this(GraphDatabase.driver(uri, AuthTokens.basic(usuario, senha), Objects.requireNonNull(config, "config")));
    }

    /**
     * Configuração do driver para o integrador: tempo limite de conexão (inclui o handshake Bolt) e
     * de obtenção de conexão do pool, e tempo máximo das novas tentativas internas de
     * {@code executeWrite}. Assim uma escrita com o Neo4j fora do ar falha em poucos segundos e o
     * retry fica com a rota.
     *
     * @param timeoutConexao tempo limite de conexão; a obtenção de conexão do pool espera o dobro
     * @param retryInterno   tempo máximo das novas tentativas internas do driver
     * @return a configuração do driver
     */
    public static Config configuracaoIntegrador(Duration timeoutConexao, Duration retryInterno) {
        return Config.builder()
                .withConnectionTimeout(timeoutConexao.toMillis(), TimeUnit.MILLISECONDS)
                .withConnectionAcquisitionTimeout(timeoutConexao.toMillis() * 2, TimeUnit.MILLISECONDS)
                .withMaxTransactionRetryTime(retryInterno.toMillis(), TimeUnit.MILLISECONDS)
                .build();
    }

    /** Para testes: recebe o driver pronto (pode ser mock). */
    EscritorNeo4j(Driver driver) {
        this.driver = Objects.requireNonNull(driver, "driver");
    }

    /**
     * Confere a conexão e cria as restrições de unicidade que tornam os {@code MERGE} idempotentes.
     * Lança exceção se o Neo4j não estiver acessível.
     */
    public void preparar() {
        driver.verifyConnectivity();
        try (Session sessao = driver.session()) {
            RESTRICOES.forEach(c -> sessao.run(c).consume());
        }
    }

    /**
     * Executa os comandos, na ordem, em uma transação. Lista vazia não abre sessão.
     *
     * @param comandos comandos de um evento
     */
    public void escrever(List<ComandoNeo4j> comandos) {
        Objects.requireNonNull(comandos, "comandos");
        if (comandos.isEmpty()) {
            return;
        }
        try (Session sessao = driver.session()) {
            sessao.executeWrite(tx -> {
                for (ComandoNeo4j comando : comandos) {
                    tx.run(comando.cypher(), comando.params()).consume();
                }
                return null;
            });
        }
    }

    /**
     * Completa com o {@code pgId} o nó criado pela API (docs/modelo-grafo.md, 6.5):
     * {@code MATCH (n:<rótulo> {id: $id}) SET n.pgId = $pgId}. Idempotente; se o nó não existe (já foi
     * excluído), não faz nada. Não passa pela API, então não gera evento ("sem eco").
     *
     * @param rotulo {@code Customer}, {@code Account}, {@code Device} ou {@code Transaction}
     * @param id     UUID canônico do nó
     * @param pgId   ID da linha no PostgreSQL
     * @throws IllegalArgumentException se o rótulo não for um dos quatro acima
     */
    public void gravarPgId(String rotulo, UUID id, long pgId) {
        escrever(List.of(comandoPgId(rotulo, id, pgId)));
    }

    static ComandoNeo4j comandoPgId(String rotulo, UUID id, long pgId) {
        if (!ROTULOS_COM_PGID.contains(rotulo)) {
            throw new IllegalArgumentException("Rótulo sem pgId: " + rotulo);
        }
        Objects.requireNonNull(id, "id");
        return new ComandoNeo4j("MATCH (n:" + rotulo + " {id: $id}) SET n.pgId = $pgId",
                Map.of("id", id.toString(), "pgId", pgId));
    }

    /** Fecha o driver (e suas conexões). */
    @Override
    public void close() {
        driver.close();
    }
}
