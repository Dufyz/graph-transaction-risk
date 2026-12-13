package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import br.ufg.inf.graphtransactionrisk.integrador.falhas.SemRetry;
import java.util.List;
import java.util.UUID;

/**
 * A decisão de risco ({@code transaction.decided}) cita códigos de regra que não estão no catálogo
 * ({@code risk_rule}). O integrador não cria linhas em {@code risk_rule} ({@code description} e
 * {@code weight} são obrigatórios e não vêm no evento), então a escrita inteira é desfeita: nem a
 * decisão nem as ligações ficam gravadas. O código especial {@code TEMPO_ESGOTADO}
 * ({@link EscritaNegocio#REGRA_TEMPO_ESGOTADO}) nunca causa esta exceção.
 *
 * <p>O catálogo não aparece sozinho em segundos, então a rota não faz retry ({@link SemRetry}): o
 * evento vai direto para a dead-letter como {@code PENDENTE}, e o reprocessador o aplica quando as
 * regras forem cadastradas (ou o marca {@code ABANDONADO} ao atingir o limite de reprocessos).
 */
public class RegraDesconhecidaException extends NegocioException implements SemRetry {

    /** UUID da transação cuja decisão foi recusada. */
    private final UUID transactionId;
    /** Códigos sem linha em {@code risk_rule}, na ordem do evento. */
    private final List<String> codigos;

    /**
     * Regras fora do catálogo.
     *
     * @param transactionId UUID da transação avaliada
     * @param codigos       códigos sem linha em {@code risk_rule}
     */
    public RegraDesconhecidaException(UUID transactionId, List<String> codigos) {
        super("Decisão de risco da Transaction " + transactionId + " cita regras fora do catálogo (risk_rule): "
                + codigos);
        this.transactionId = transactionId;
        this.codigos = List.copyOf(codigos);
    }

    /**
     * Transação cuja decisão foi recusada.
     *
     * @return o UUID canônico da transação
     */
    public UUID transactionId() {
        return transactionId;
    }

    /**
     * Códigos que faltam no catálogo.
     *
     * @return lista imutável, na ordem do evento
     */
    public List<String> codigos() {
        return codigos;
    }
}
