/**
 * Mapeamento entre o ID do PostgreSQL ({@code pgId}) e o UUID canônico ({@code docs/mapeamento-ids.md}).
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds} cria o UUID na primeira
 * vez que uma entidade do desktop aparece e controla a ordem dos eventos: uma escrita só é aplicada
 * se o {@code occurredAt} do evento for mais recente que o {@code last_occurred_at} da entidade
 * (regra 7). {@link br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsJdbc} é a
 * implementação sobre {@code integracao.id_mapping} e também cria o schema {@code integracao}
 * ({@code db/schema-integracao.sql}).
 */
package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;
