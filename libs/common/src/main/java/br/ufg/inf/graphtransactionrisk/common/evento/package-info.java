/**
 * Contrato dos eventos trocados pelo Redis Pub/Sub.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation} é o envelope de um evento
 * (identificação, origem, momento e {@code payload}), com fábricas para eventos do desktop e da API.
 * {@link br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos} converte o envelope de e para
 * JSON, e {@link br.ufg.inf.graphtransactionrisk.common.evento.Canais} reúne os nomes dos canais.
 *
 * <p>O formato do envelope, os tipos de evento e exemplos completos estão em
 * {@code docs/esquema-eventos.md}; este pacote é a implementação desse esquema em Java.
 */
package br.ufg.inf.graphtransactionrisk.common.evento;
