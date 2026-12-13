package br.ufg.inf.graphtransactionrisk.integrador.falhas;

/** Falha de acesso à tabela {@code integracao.dead_letter}. */
public class DeadLetterException extends RuntimeException {

    /**
     * Falha causada por outra exceção.
     *
     * @param mensagem descrição da falha
     * @param causa    exceção original (em geral, a {@link java.sql.SQLException})
     */
    public DeadLetterException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }

    /**
     * Falha sem exceção de origem (por exemplo, recurso já fechado).
     *
     * @param mensagem descrição da falha
     */
    public DeadLetterException(String mensagem) {
        super(mensagem);
    }
}
