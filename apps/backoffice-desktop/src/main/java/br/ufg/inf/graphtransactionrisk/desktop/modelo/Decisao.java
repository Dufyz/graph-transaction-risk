package br.ufg.inf.graphtransactionrisk.desktop.modelo;

/**
 * Decisão sobre uma transação. {@link #REVISAR} é a única que depende de um analista; ele a troca por {@link #APROVAR} ou {@link #BLOQUEAR}.
 */
public enum Decisao {
    APROVAR,
    REVISAR,
    BLOQUEAR
}
