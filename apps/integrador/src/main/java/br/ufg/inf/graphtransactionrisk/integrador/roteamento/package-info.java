/**
 * Rotas Camel do integrador.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento} define três rotas:
 * a de entrada valida o envelope
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.roteamento.ValidadorEnvelope}) e escolhe o
 * destino pelo canal; {@code pg-para-neo} traduz os eventos do desktop e grava no Neo4j;
 * {@code neo-para-pg} traduz os eventos da API, grava no PostgreSQL e completa o {@code pgId} do nó.
 * As duas últimas começam pelo receptor idempotente (consulta a {@code processed_event}) e só
 * registram o evento depois de uma escrita bem-sucedida.
 *
 * <p>Falhas: {@link br.ufg.inf.graphtransactionrisk.integrador.roteamento.EventoInvalidoException}
 * vai direto para a dead-letter; as demais exceções passam pelo retry com backoff antes. Os passos
 * internos ({@code VerificadorDuplicata}, {@code AplicadorEscrita}, {@code AplicadorEscritaNegocio},
 * {@code CompletadorPgId}, {@code RegistradorProcessado}) são package-private. Detalhes em
 * {@code docs/tratamento-falhas.md} e {@code docs/sincronizacao-api-postgres.md}.
 */
package br.ufg.inf.graphtransactionrisk.integrador.roteamento;
