package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

/** Falha de acesso à tabela {@code integracao.id_mapping}. */
public class MapeamentoIdsException extends RuntimeException {

    /**
     * Falha causada por outra exceção.
     *
     * @param mensagem descrição da falha
     * @param causa    exceção original (em geral, a {@link java.sql.SQLException})
     */
    public MapeamentoIdsException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }

    /**
     * Falha sem exceção de origem (por exemplo, recurso já fechado).
     *
     * @param mensagem descrição da falha
     */
    public MapeamentoIdsException(String mensagem) {
        super(mensagem);
    }
}
