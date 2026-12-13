/**
 * Escrita no esquema de negócio do PostgreSQL (sentido API → PostgreSQL).
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocio} aplica uma
 * {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio} em uma transação: UUID
 * sem mapeamento vira {@code INSERT}, UUID mapeado vira {@code UPDATE} ou {@code DELETE} só se o
 * evento for mais recente; a decisão de risco é um upsert por transação, ordenado por
 * {@code evaluated_at}. {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocioJdbc}
 * grava direto por JDBC, sem passar pelo desktop, então nada volta para {@code spd.pg.events}.
 *
 * <p>Exceções:
 * {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.EntidadeNaoSincronizadaException} (pai
 * ainda não sincronizado; transitória),
 * {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.RestricaoNegocioException} (restrição de
 * integridade; sem retry),
 * {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.RegraDesconhecidaException} (regra de risco
 * fora do catálogo; sem retry) e {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.NegocioException}
 * (demais falhas). Regras em {@code docs/sincronizacao-api-postgres.md}.
 */
package br.ufg.inf.graphtransactionrisk.integrador.postgres;
