package br.ufg.inf.graphtransactionrisk.integrador.postgres;

/** Falha de acesso ao esquema de negócio do PostgreSQL (transitória, salvo as subclasses). */
public class NegocioException extends RuntimeException {

    /**
     * Falha causada por outra exceção.
     *
     * @param mensagem descrição da falha
     * @param causa    exceção original (em geral, a {@link java.sql.SQLException})
     */
    public NegocioException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }

    /**
     * Falha sem exceção de origem (por exemplo, recurso já fechado).
     *
     * @param mensagem descrição da falha
     */
    public NegocioException(String mensagem) {
        super(mensagem);
    }
}
