package br.ufg.inf.graphtransactionrisk.riskengine;

/** Decisão sobre uma transação, definida pela faixa do score ({@code docs/regras-risco.md}, seção 3). */
public enum Decisao {

    /** Score abaixo do limite de revisão: a transação segue normalmente. */
    APROVAR,

    /** Score entre os limites, ou avaliação incompleta: vai para a fila de revisão do analista. */
    REVISAR,

    /** Score igual ou acima do limite de bloqueio: a transação é bloqueada. */
    BLOQUEAR;

    /**
     * Decisão correspondente ao score.
     *
     * @param score          score da transação
     * @param limiteRevisar  menor score que leva a {@link #REVISAR} (padrão 40)
     * @param limiteBloquear menor score que leva a {@link #BLOQUEAR} (padrão 70)
     * @return {@link #BLOQUEAR} se {@code score >= limiteBloquear}, {@link #REVISAR} se
     *         {@code score >= limiteRevisar}, senão {@link #APROVAR}
     */
    public static Decisao paraScore(int score, int limiteRevisar, int limiteBloquear) {
        if (score >= limiteBloquear) {
            return BLOQUEAR;
        }
        if (score >= limiteRevisar) {
            return REVISAR;
        }
        return APROVAR;
    }
}
