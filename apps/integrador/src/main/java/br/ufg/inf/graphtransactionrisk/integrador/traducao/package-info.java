/**
 * Message Translators: evento → modelo canônico → escrita no destino.
 *
 * <p>Sentido desktop → Neo4j: cada
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutor} converte o evento em uma
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.Traducao} (resolvendo os {@code pgId} em
 * UUID pelo mapeador) e depois em comandos Cypher. Sentido API → PostgreSQL: cada
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApi} converte o evento em uma
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.TraducaoApi} e depois em uma
 * {@link br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio}, sem acessar banco.
 *
 * <p>{@link br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores} lista os tradutores de
 * cada sentido: {@code Customer}, {@code Account}, {@code Device}, {@code AccountDevice} e
 * {@code Transaction} nos dois; no sentido API → PostgreSQL também {@code RiskDecision}
 * ({@code transaction.decided},
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApiRiskDecision}). Dados
 * ausentes ou inválidos geram
 * {@link br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException}. Os formatos estão
 * em {@code docs/esquema-eventos.md} e as escritas no grafo em {@code docs/modelo-grafo.md}, seção 6.
 */
package br.ufg.inf.graphtransactionrisk.integrador.traducao;
