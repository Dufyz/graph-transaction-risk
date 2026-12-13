package br.ufg.inf.graphtransactionrisk.integrador.falhas;

/** Situação de uma linha de {@code integracao.dead_letter}. */
public enum StatusDeadLetter {

    /** Falha transitória (Neo4j ou PostgreSQL fora do ar...): o reprocessador tenta de novo. */
    PENDENTE,

    /** Evento inválido (JSON, envelope ou dados): nunca é reprocessado automaticamente. */
    INVALIDO,

    /** Reprocessado com sucesso ({@code APLICADO}, {@code OBSOLETO} ou {@code DUPLICADO}). */
    REPROCESSADO,

    /** Esgotou o limite de reprocessos: fica para análise manual. */
    ABANDONADO
}
