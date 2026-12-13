/**
 * Simulador de transações e medição de latência de {@code POST /transactions/evaluate}
 * ({@code docs/latencia.md}).
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.simulador.SimuladorLatencia} carrega uma massa
 * só no Neo4j (a não ser com {@code carregar=false}), gera transações por perfil
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.simulador.GeradorTransacoes},
 * {@link br.ufg.inf.graphtransactionrisk.integrador.simulador.MixTransacoes}), grava-as no grafo e as
 * envia à risk-api em fases de taxa fixa e de concorrência fixa
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.simulador.ExecutorCarga}). O resultado sai em
 * {@code resumo.md} e {@code amostras.csv}
 * ({@link br.ufg.inf.graphtransactionrisk.integrador.simulador.Relatorio}).
 *
 * <p>O simulador não passa pelo Redis, pelo integrador nem pelo PostgreSQL: mede a avaliação, não a
 * sincronização.
 */
package br.ufg.inf.graphtransactionrisk.integrador.simulador;
