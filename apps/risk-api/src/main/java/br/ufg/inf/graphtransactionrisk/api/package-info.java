/**
 * API REST de avaliação de risco e investigação de fraude sobre o grafo Neo4j.
 *
 * <p>Sobe com {@link br.ufg.inf.graphtransactionrisk.api.RiskApiApplication}. A API consulta o grafo,
 * avalia transações com o motor de regras ({@code risk-engine}) e publica as decisões em
 * {@code spd.neo.events} para o integrador gravar no PostgreSQL. A documentação OpenAPI fica em
 * {@code /v3/api-docs} e a Swagger UI em {@code /swagger-ui/index.html}.
 */
package br.ufg.inf.graphtransactionrisk.api;
