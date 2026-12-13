package br.ufg.inf.graphtransactionrisk.desktop.infra;

import java.nio.file.Path;
import java.util.Map;

/**
 * Dados de conexão com o PostgreSQL.
 *
 * @param host servidor do banco
 * @param porta porta do banco
 * @param banco nome do banco
 * @param usuario usuário do banco
 * @param senha senha do banco
 */
public record ConfiguracaoBanco(String host, String porta, String banco, String usuario, String senha) {

    /**
     * Lê {@code POSTGRES_HOST}, {@code POSTGRES_PORT}, {@code POSTGRES_DB}, {@code POSTGRES_USER} e {@code POSTGRES_PASSWORD} do ambiente ou do {@code .env}. Só a senha é obrigatória.
     *
     * @return configuração do banco
     * @throws IllegalStateException se {@code POSTGRES_PASSWORD} não estiver definida
     */
    public static ConfiguracaoBanco carregar() {
        return carregar(System.getenv(), Path.of("").toAbsolutePath());
    }

    static ConfiguracaoBanco carregar(Map<String, String> ambiente, Path pasta) {
        ArquivoEnv env = ArquivoEnv.carregar(ambiente, pasta);
        String senha = env.valor("POSTGRES_PASSWORD", null);
        if (senha == null) {
            throw new IllegalStateException(
                    "Defina POSTGRES_PASSWORD no ambiente ou em um arquivo .env na raiz do projeto");
        }
        return new ConfiguracaoBanco(
                env.valor("POSTGRES_HOST", "localhost"),
                env.valor("POSTGRES_PORT", "5432"),
                env.valor("POSTGRES_DB", "risco"),
                env.valor("POSTGRES_USER", "risco"),
                senha);
    }

    /**
     * Monta a URL JDBC.
     *
     * @return URL no formato {@code jdbc:postgresql://host:porta/banco}
     */
    public String url() {
        return "jdbc:postgresql://" + host + ":" + porta + "/" + banco;
    }
}
