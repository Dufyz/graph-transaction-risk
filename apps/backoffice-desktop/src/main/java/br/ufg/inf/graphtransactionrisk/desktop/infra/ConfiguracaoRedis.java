package br.ufg.inf.graphtransactionrisk.desktop.infra;

import java.nio.file.Path;
import java.util.Map;

/**
 * Endereço do Redis onde o desktop publica os eventos.
 *
 * @param uri URI do Redis, por exemplo {@code redis://localhost:6379}
 */
public record ConfiguracaoRedis(String uri) {

    public static final String URI_PADRAO = "redis://localhost:6379";

    /**
     * Lê {@code REDIS_URI} do ambiente ou do {@code .env}; sem ela, usa {@value #URI_PADRAO}.
     *
     * @return configuração do Redis
     */
    public static ConfiguracaoRedis carregar() {
        return carregar(System.getenv(), Path.of("").toAbsolutePath());
    }

    static ConfiguracaoRedis carregar(Map<String, String> ambiente, Path pasta) {
        return new ConfiguracaoRedis(ArquivoEnv.carregar(ambiente, pasta).valor("REDIS_URI", URI_PADRAO));
    }
}
