/**
 * Eventos já processados, base do receptor idempotente.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados}
 * consulta e registra o {@code eventId} em {@code integracao.processed_event}; a implementação é
 * {@link br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosJdbc}.
 * A rota consulta logo depois da validação do envelope e registra só depois de a escrita no destino
 * terminar sem erro, então um evento que falhou pode ser reprocessado ({@code docs/mapeamento-ids.md}).
 */
package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;
