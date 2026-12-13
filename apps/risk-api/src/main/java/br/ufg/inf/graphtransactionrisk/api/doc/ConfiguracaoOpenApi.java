package br.ufg.inf.graphtransactionrisk.api.doc;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Metadados da documentação OpenAPI. A especificação fica em {@code /v3/api-docs} e a Swagger UI em
 * {@code /swagger-ui/index.html}.
 */
@Configuration
public class ConfiguracaoOpenApi {

    /**
     * Metadados da especificação OpenAPI.
     *
     * @return a definição com título, versão e descrição
     */
    @Bean
    OpenAPI openApi() {
        return new OpenAPI().info(new Info()
                .title("risk-api")
                .version("0.1.0")
                .description("API de avaliação de risco de transações e investigação de fraude sobre o grafo "
                        + "Neo4j. Consulta o grafo, avalia transações com o motor de regras e publica as "
                        + "decisões para o integrador."));
    }
}
