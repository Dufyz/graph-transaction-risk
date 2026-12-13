package br.ufg.inf.graphtransactionrisk.riskengine;

/**
 * Regra de risco: um sinal independente que, se disparar, soma o seu peso ao score.
 *
 * <p>O {@link MotorRisco} chama {@link #dispara} de várias regras ao mesmo tempo, em threads
 * diferentes, então as implementações não devem guardar estado mutável. Uma exceção lançada por
 * {@code dispara} não derruba a avaliação: a regra conta como não concluída (ver
 * {@link MotorRisco#avaliar}).
 */
public interface Regra {

    /**
     * Código da regra, gravado em {@link AvaliacaoRisco#regras()} quando ela dispara.
     *
     * @return código em maiúsculas, por exemplo {@code VALOR_ALTO}
     */
    String codigo();

    /**
     * Quanto a regra soma ao score quando dispara.
     *
     * @return peso, de 0 a {@value MotorRisco#SCORE_MAXIMO}
     */
    int peso();

    /**
     * Avalia a regra para a transação.
     *
     * @param transacao transação em avaliação
     * @return {@code true} se o sinal de risco estiver presente
     */
    boolean dispara(Transacao transacao);
}
