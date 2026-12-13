package br.ufg.inf.graphtransactionrisk.integrador.neo4j;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Um comando Cypher com seus parâmetros. Os parâmetros são copiados (aceitam {@code null}, que o
 * Cypher trata como ausência de valor) e ficam imutáveis.
 *
 * @param cypher texto do comando, com parâmetros {@code $nome}
 * @param params valores dos parâmetros; {@code null} vira mapa vazio
 */
public record ComandoNeo4j(String cypher, Map<String, Object> params) {

    /**
     * Copia os parâmetros.
     *
     * @throws NullPointerException se {@code cypher} for nulo
     */
    public ComandoNeo4j {
        Objects.requireNonNull(cypher, "cypher");
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }
}
