package br.ufg.inf.graphtransactionrisk.integrador.traducao;

/**
 * Evento com dados que não permitem montar a entidade canônica (campo ausente, tipo errado...).
 * Também é lançada pelo {@code EscritorNegocioJdbc} quando o dado contradiz o mapeamento de IDs (por
 * exemplo, UUID já mapeado para outra entidade). Na rota, vira dead letter {@code INVALIDO}, sem retry.
 */
public class DadoInvalidoException extends RuntimeException {

    /**
     * Dado inválido sem exceção de origem.
     *
     * @param mensagem qual campo e por quê
     */
    public DadoInvalidoException(String mensagem) {
        super(mensagem);
    }

    /**
     * Dado inválido detectado por um erro de conversão.
     *
     * @param mensagem qual campo e por quê
     * @param causa    erro de conversão original (data, número ou UUID)
     */
    public DadoInvalidoException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }
}
