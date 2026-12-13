/**
 * Publicação de eventos no Redis.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis} serializa um
 * {@link br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation} e o publica em um canal, sem
 * bloquear quem chama e sem lançar exceção de rede: o resultado vem em um
 * {@link java.util.concurrent.CompletableFuture} e as falhas são registradas em log. Redis Pub/Sub
 * não guarda mensagens, então um evento publicado com o Redis fora do ar se perde.
 *
 * <p>Os testes do publicador estão descritos em {@code docs/testes-common.md}.
 */
package br.ufg.inf.graphtransactionrisk.common.publicador;
