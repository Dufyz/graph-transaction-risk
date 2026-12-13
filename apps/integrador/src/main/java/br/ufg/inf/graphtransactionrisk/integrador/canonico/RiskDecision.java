package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Decisão de risco de uma transação no modelo canônico (docs/modelo-canonico.md), relação 1:1 com
 * {@link Transaction}: não tem ID próprio, a chave é o UUID da transação avaliada.
 *
 * @param transactionId UUID da transação avaliada ({@code payload.canonicalId} de
 *                      {@code transaction.decided})
 * @param score         score de 0 a 100
 * @param decision      {@code APROVAR}, {@code REVISAR} ou {@code BLOQUEAR}
 * @param evaluatedAt   momento da avaliação
 * @param rules         códigos das regras disparadas, sem repetição e na ordem do evento; pode conter
 *                      {@code TEMPO_ESGOTADO} (docs/regras-risco.md, seção 4); vazia se nenhuma disparou
 */
public record RiskDecision(UUID transactionId, int score, String decision, Instant evaluatedAt,
                           List<String> rules) {

    /**
     * Copia a lista de regras (imutável; {@code null} vira lista vazia).
     *
     * @throws NullPointerException se algum código for nulo
     */
    public RiskDecision {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }
}
