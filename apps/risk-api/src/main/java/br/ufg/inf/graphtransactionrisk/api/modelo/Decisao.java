package br.ufg.inf.graphtransactionrisk.api.modelo;

/** Decisão de risco gravada na transação. */
public enum Decisao {
    /** Transação aprovada. */
    APROVAR,
    /** Transação enviada à revisão do analista. */
    REVISAR,
    /** Transação bloqueada. */
    BLOQUEAR
}
