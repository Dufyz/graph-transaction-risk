/**
 * Massa de dados de demonstração ({@code docs/gerador-de-massa.md}).
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.massa.GeradorMassa} gera, de forma
 * determinística, contas normais e cenários de fraude
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa}).
 * {@link br.ufg.inf.graphtransactionrisk.integrador.massa.CargaDemo} grava essa massa direto no
 * PostgreSQL e no Neo4j, sem passar pelo Redis nem pelo integrador, apagando antes a carga anterior.
 * {@link br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa} lê as conexões do
 * ambiente ou do {@code .env}; o {@code IntegradorMain} e o simulador usam a mesma classe.
 */
package br.ufg.inf.graphtransactionrisk.integrador.massa;
