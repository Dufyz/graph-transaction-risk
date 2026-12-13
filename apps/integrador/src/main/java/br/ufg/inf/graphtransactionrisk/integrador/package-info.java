/**
 * Integrador: sincroniza o PostgreSQL e o Neo4j a partir dos eventos publicados no Redis.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.IntegradorMain} confere os dois bancos, sobe o
 * Apache Camel com as rotas do pacote {@code roteamento} e assina {@code spd.pg.events} (desktop →
 * Neo4j) e {@code spd.neo.events} (API → PostgreSQL). Eventos que falham vão para a dead-letter
 * ({@code integracao.dead_letter} e {@code spd.dlq}) e são reprocessados periodicamente.
 *
 * <p>O mesmo módulo traz a carga de dados de demonstração (pacote {@code massa}) e o simulador de
 * latência da avaliação de risco (pacote {@code simulador}). A visão geral e os comandos estão no
 * {@code README.md} do módulo.
 */
package br.ufg.inf.graphtransactionrisk.integrador;
