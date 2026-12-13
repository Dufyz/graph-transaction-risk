/**
 * Entrada do integrador: assinatura dos canais Redis Pub/Sub.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis} assina os canais e
 * entrega cada mensagem, como texto, ao endpoint Camel {@code direct:crud}, com o canal de origem em
 * um header. A entrega usa uma única thread, para preservar a ordem de chegada; o retry da rota
 * roda nessa thread e segura as mensagens seguintes. {@code spd.dlq} não pode ser assinado.
 *
 * <p>Redis Pub/Sub não guarda mensagens: o que for publicado com o integrador fora do ar se perde
 * ({@code docs/esquema-eventos.md}, "Garantias e limitações").
 */
package br.ufg.inf.graphtransactionrisk.integrador.entrada;
