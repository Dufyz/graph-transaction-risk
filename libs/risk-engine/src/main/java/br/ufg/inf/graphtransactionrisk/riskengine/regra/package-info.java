/**
 * Catálogo de regras de risco ({@code docs/regras-risco.md}, seção 1).
 *
 * <table>
 *   <caption>Regras, pesos e parâmetros padrão</caption>
 *   <tr><th>Código</th><th>Classe</th><th>Dispara quando</th><th>Peso</th></tr>
 *   <tr><td>{@code VELOCIDADE}</td><td>{@link br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraVelocidade}</td>
 *       <td>5 ou mais envios da conta de origem na última hora</td><td>25</td></tr>
 *   <tr><td>{@code VALOR_ALTO}</td><td>{@link br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraValorAlto}</td>
 *       <td>valor maior ou igual a R$ 5.000,00</td><td>30</td></tr>
 *   <tr><td>{@code DISPOSITIVO_NOVO}</td><td>{@link br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraDispositivoNovo}</td>
 *       <td>dispositivo nunca usado pela conta, ou usado pela primeira vez há menos de 24 horas</td><td>20</td></tr>
 *   <tr><td>{@code DISPOSITIVO_COMPARTILHADO}</td>
 *       <td>{@link br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraDispositivoCompartilhado}</td>
 *       <td>dispositivo também usado por 2 ou mais outras contas</td><td>25</td></tr>
 *   <tr><td>{@code CICLO}</td><td>{@link br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraCiclo}</td>
 *       <td>a transação fecha um ciclo de 3 a 5 contas nos últimos 7 dias</td><td>40</td></tr>
 * </table>
 *
 * <p>Todas as regras são imutáveis e seguras para uso concorrente. Os parâmetros (janelas, limites,
 * mínimos) podem ser trocados pelos construtores completos.
 */
package br.ufg.inf.graphtransactionrisk.riskengine.regra;
