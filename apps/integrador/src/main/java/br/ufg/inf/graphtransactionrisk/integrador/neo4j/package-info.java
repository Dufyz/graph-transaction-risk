/**
 * Escrita no Neo4j.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j} cria as restrições de
 * unicidade na partida e executa os
 * {@link br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j} de um evento em uma única
 * transação. Também grava o {@code pgId} nos nós criados pela API. As escritas idempotentes
 * ({@code MERGE}) estão em {@code docs/modelo-grafo.md}, seções 5 e 6.
 */
package br.ufg.inf.graphtransactionrisk.integrador.neo4j;
