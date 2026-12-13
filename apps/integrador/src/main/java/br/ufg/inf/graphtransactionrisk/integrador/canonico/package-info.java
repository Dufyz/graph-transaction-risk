/**
 * Modelo canônico das entidades ({@code docs/modelo-canonico.md}).
 *
 * <p>Records imutáveis, identificados por UUID:
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer} (com o
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.Address} como objeto de valor),
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.Account},
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.Device},
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.AccountDevice} (relação N:M, sem ID
 * próprio), {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.Transaction} e
 * {@link br.ufg.inf.graphtransactionrisk.integrador.canonico.RiskDecision} (1:1 com a transação,
 * identificada pelo UUID dela). São o passo intermediário dos tradutores, entre o evento e a escrita
 * no destino.
 */
package br.ufg.inf.graphtransactionrisk.integrador.canonico;
