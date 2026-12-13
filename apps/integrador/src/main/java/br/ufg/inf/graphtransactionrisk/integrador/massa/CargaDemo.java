package br.ufg.inf.graphtransactionrisk.integrador.massa;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Carga dos dados de demonstração nos dois bancos (PostgreSQL e Neo4j).
 *
 * <p>Uso: {@code mvn -pl apps/integrador exec:java@carga-demo}. É idempotente: rodar de novo apaga a carga
 * anterior (só os dados de demonstração) e recria tudo, com datas relativas a "agora".
 */
public final class CargaDemo {

    private CargaDemo() {
    }

    /**
     * Gera a massa padrão ({@link GeradorMassa#SEMENTE_PADRAO}, instante atual) e a carrega nos dois
     * bancos, com as conexões de {@link ConfiguracaoMassa#carregar()}.
     *
     * @param args ignorados
     * @throws SQLException se a carga no PostgreSQL falhar
     */
    public static void main(String[] args) throws SQLException {
        ConfiguracaoMassa config = ConfiguracaoMassa.carregar();
        DadosMassa dados = GeradorMassa.gerar(GeradorMassa.SEMENTE_PADRAO, Instant.now().truncatedTo(ChronoUnit.SECONDS));

        executar(config, dados);

        System.out.printf("Carga concluída: %d clientes, %d contas, %d dispositivos, %d transações.%n",
                dados.clientes().size(), dados.contas().size(), dados.dispositivos().size(),
                dados.transacoes().size());
        System.out.println("Cenários de fraude injetados: dispositivo compartilhado, ciclo de 3 contas, "
                + "ciclo de 5 contas e conta-laranja (ver docs/gerador-de-massa.md).");
    }

    /**
     * Carrega a massa só no Neo4j, sem {@code pgId} (como nós criados fora do desktop). Usado pelo
     * simulador de latência, que só consulta o grafo. Idempotente, como a carga completa.
     *
     * @param config conexão com o Neo4j (os campos do PostgreSQL não são usados)
     * @param dados  massa a carregar
     */
    public static void carregarSoNeo4j(ConfiguracaoMassa config, DadosMassa dados) {
        CargaNeo4j.carregar(config, dados, Map.of());
    }

    /**
     * PostgreSQL primeiro (transação única); depois o Neo4j, com os IDs gerados pelo PostgreSQL.
     *
     * @param config conexões com os dois bancos
     * @param dados  massa a carregar
     * @throws SQLException          se a carga no PostgreSQL falhar (nada fica gravado nele)
     * @throws IllegalStateException se o PostgreSQL foi carregado mas o Neo4j falhou
     */
    public static void executar(ConfiguracaoMassa config, DadosMassa dados) throws SQLException {
        Map<String, Long> pgIds;
        try (Connection conexao = DriverManager.getConnection(config.pgUrl(), config.pgUsuario(), config.pgSenha())) {
            pgIds = CargaPostgres.carregar(conexao, dados);
        }
        try {
            CargaNeo4j.carregar(config, dados, pgIds);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "PostgreSQL carregado, mas o Neo4j falhou. Corrija e rode a carga de novo (é idempotente).", e);
        }
    }
}
