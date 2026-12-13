/**
 * Tratamento de falhas: retry, dead-letter e reprocessamento ({@code docs/tratamento-falhas.md}).
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas} lê os parâmetros
 * {@code INTEGRADOR_RETRY_*} e {@code INTEGRADOR_REPROCESSO_*}.
 * {@link br.ufg.inf.graphtransactionrisk.integrador.falhas.PoliticaRetry} decide se a rota tenta de
 * novo. Esgotadas as tentativas (ou com evento inválido), o
 * {@link br.ufg.inf.graphtransactionrisk.integrador.falhas.EncaminhadorDlq} grava o evento em
 * {@code integracao.dead_letter}
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.falhas.RepositorioDeadLetter}) e publica um
 * {@link br.ufg.inf.graphtransactionrisk.integrador.falhas.EnvelopeDlq} em {@code spd.dlq}
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.falhas.PublicadorDlq}).
 *
 * <p>O {@link br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador} reenvia pela rota
 * normal as dead letters {@code PENDENTE}, na partida e a cada intervalo. {@code spd.dlq} é só
 * publicado: nenhum módulo o assina, e a tabela é o registro persistente.
 */
package br.ufg.inf.graphtransactionrisk.integrador.falhas;
