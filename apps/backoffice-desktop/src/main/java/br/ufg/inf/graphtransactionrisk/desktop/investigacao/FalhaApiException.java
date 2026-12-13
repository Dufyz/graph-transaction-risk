package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

/**
 * Falha ao consultar a risk-api. A mensagem é escrita para o usuário final.
 */
public class FalhaApiException extends RuntimeException {

    /**
     * Cria a falha só com a mensagem.
     *
     * @param mensagem descrição da falha
     */
    public FalhaApiException(String mensagem) {
        super(mensagem);
    }

    /**
     * Cria a falha com a mensagem e o erro original.
     *
     * @param mensagem descrição da falha
     * @param causa erro original
     */
    public FalhaApiException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }
}
