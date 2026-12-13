package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;

/** Falha de acesso à tabela {@code integracao.processed_event}. */
public class EventosProcessadosException extends RuntimeException {

    /**
     * Falha causada por outra exceção.
     *
     * @param mensagem descrição da falha
     * @param causa    exceção original (em geral, a {@link java.sql.SQLException})
     */
    public EventosProcessadosException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }

    /**
     * Falha sem exceção de origem (por exemplo, recurso já fechado).
     *
     * @param mensagem descrição da falha
     */
    public EventosProcessadosException(String mensagem) {
        super(mensagem);
    }
}
