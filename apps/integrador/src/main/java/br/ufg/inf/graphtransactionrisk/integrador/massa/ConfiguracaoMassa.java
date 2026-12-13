package br.ufg.inf.graphtransactionrisk.integrador.massa;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Conexões com os bancos, lidas do ambiente ou do arquivo {@code .env} (procurado a partir
 * da pasta atual para cima; vale o primeiro encontrado), com os mesmos nomes de variáveis do
 * {@code .env.example}, mais {@code POSTGRES_HOST} e {@code NEO4J_HOST}. A variável de ambiente tem
 * precedência sobre o {@code .env}. Usada pela carga de demonstração, pelo {@code IntegradorMain} e
 * pelo simulador de latência.
 *
 * @param pgUrl        URL JDBC do PostgreSQL
 * @param pgUsuario    usuário do PostgreSQL
 * @param pgSenha      senha do PostgreSQL
 * @param neo4jUri     endereço Bolt do Neo4j
 * @param neo4jUsuario usuário do Neo4j
 * @param neo4jSenha   senha do Neo4j
 */
public record ConfiguracaoMassa(String pgUrl, String pgUsuario, String pgSenha,
                                String neo4jUri, String neo4jUsuario, String neo4jSenha) {

    /**
     * Lê as conexões dos dois bancos. Padrões: {@code POSTGRES_HOST} {@code localhost},
     * {@code POSTGRES_PORT} {@code 5432}, {@code POSTGRES_DB} {@code risco}, {@code POSTGRES_USER}
     * {@code risco}, {@code NEO4J_HOST} {@code localhost}, {@code NEO4J_BOLT_PORT} {@code 7687} e
     * {@code NEO4J_USER} {@code neo4j}.
     *
     * @return a configuração
     * @throws IllegalStateException se faltar {@code POSTGRES_PASSWORD} ou {@code NEO4J_PASSWORD}, ou se
     *                               o {@code .env} encontrado não puder ser lido
     */
    public static ConfiguracaoMassa carregar() {
        Map<String, String> arquivo = lerArquivoEnv();
        String pgSenha = valor("POSTGRES_PASSWORD", arquivo, null);
        String neoSenha = valor("NEO4J_PASSWORD", arquivo, null);
        if (pgSenha == null || neoSenha == null) {
            throw new IllegalStateException(
                    "Defina POSTGRES_PASSWORD e NEO4J_PASSWORD no ambiente ou em um arquivo .env na raiz do projeto");
        }
        String pgUrl = "jdbc:postgresql://" + valor("POSTGRES_HOST", arquivo, "localhost") + ":"
                + valor("POSTGRES_PORT", arquivo, "5432") + "/" + valor("POSTGRES_DB", arquivo, "risco");
        String neoUri = "bolt://" + valor("NEO4J_HOST", arquivo, "localhost") + ":"
                + valor("NEO4J_BOLT_PORT", arquivo, "7687");
        return new ConfiguracaoMassa(pgUrl, valor("POSTGRES_USER", arquivo, "risco"), pgSenha,
                neoUri, valor("NEO4J_USER", arquivo, "neo4j"), neoSenha);
    }

    /**
     * Só as conexões do Neo4j (os campos do PostgreSQL ficam nulos), para quem não usa o PostgreSQL,
     * como o simulador de latência. Exige apenas {@code NEO4J_PASSWORD}.
     *
     * @return a configuração, com {@code pgUrl}, {@code pgUsuario} e {@code pgSenha} nulos
     * @throws IllegalStateException se faltar {@code NEO4J_PASSWORD}
     */
    public static ConfiguracaoMassa carregarSoNeo4j() {
        Map<String, String> arquivo = lerArquivoEnv();
        String neoSenha = valor("NEO4J_PASSWORD", arquivo, null);
        if (neoSenha == null) {
            throw new IllegalStateException("Defina NEO4J_PASSWORD no ambiente ou em um arquivo .env na raiz do projeto");
        }
        String neoUri = "bolt://" + valor("NEO4J_HOST", arquivo, "localhost") + ":"
                + valor("NEO4J_BOLT_PORT", arquivo, "7687");
        return new ConfiguracaoMassa(null, null, null, neoUri, valor("NEO4J_USER", arquivo, "neo4j"), neoSenha);
    }

    /**
     * Valor de {@code chave} no ambiente ou no {@code .env}, ou {@code padrao}.
     *
     * @param chave  nome da variável
     * @param padrao valor quando a variável não existe (no ambiente, em branco conta como ausente)
     * @return o valor encontrado, ou {@code padrao}
     */
    public static String variavel(String chave, String padrao) {
        return valor(chave, lerArquivoEnv(), padrao);
    }

    private static String valor(String chave, Map<String, String> arquivo, String padrao) {
        String ambiente = System.getenv(chave);
        if (ambiente != null && !ambiente.isBlank()) {
            return ambiente;
        }
        return arquivo.getOrDefault(chave, padrao);
    }

    private static Map<String, String> lerArquivoEnv() {
        Map<String, String> valores = new HashMap<>();
        Path pasta = Path.of("").toAbsolutePath();
        while (pasta != null) {
            Path env = pasta.resolve(".env");
            if (Files.isRegularFile(env)) {
                try {
                    for (String linha : Files.readAllLines(env)) {
                        String limpa = linha.strip();
                        int igual = limpa.indexOf('=');
                        if (!limpa.isEmpty() && !limpa.startsWith("#") && igual > 0) {
                            valores.put(limpa.substring(0, igual).strip(), limpa.substring(igual + 1).strip());
                        }
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("Não foi possível ler " + env, e);
                }
                return valores;
            }
            pasta = pasta.getParent();
        }
        return valores;
    }
}
