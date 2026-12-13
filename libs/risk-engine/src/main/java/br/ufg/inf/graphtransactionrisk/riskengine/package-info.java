/**
 * Motor de avaliação de risco de transações financeiras.
 *
 * <p>O {@link br.ufg.inf.graphtransactionrisk.riskengine.MotorRisco} aplica a uma
 * {@link br.ufg.inf.graphtransactionrisk.riskengine.Transacao} um conjunto de
 * {@link br.ufg.inf.graphtransactionrisk.riskengine.Regra regras} independentes, em paralelo e com
 * tempo limite. Cada regra que dispara soma o seu peso ao score (limitado a 100), e o score define a
 * {@link br.ufg.inf.graphtransactionrisk.riskengine.Decisao}. O resultado é uma
 * {@link br.ufg.inf.graphtransactionrisk.riskengine.AvaliacaoRisco}.
 *
 * <p>O módulo não depende do Neo4j: as regras que precisam do histórico usam a interface
 * {@link br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo}, implementada pela API. As regras
 * do catálogo estão no pacote {@code regra}; a especificação está em {@code docs/regras-risco.md}.
 */
package br.ufg.inf.graphtransactionrisk.riskengine;
