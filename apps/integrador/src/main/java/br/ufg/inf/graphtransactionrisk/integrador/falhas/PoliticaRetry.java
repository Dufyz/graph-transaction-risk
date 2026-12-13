package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import org.apache.camel.Exchange;
import org.apache.camel.Predicate;

/**
 * Decide, a cada falha transitória, se o Camel tenta de novo ({@code retryWhile} da
 * {@code onException}): sim enquanto o contador de retentativas não passar de
 * {@link ConfiguracaoFalhas#retryMax()}, e nunca no reenvio feito pelo {@link Reprocessador}
 * (header {@value EncaminhadorDlq#HEADER_DLQ_ID}): lá o próprio ciclo de reprocesso é o retry, e
 * esperar o backoff só atrasaria as demais dead letters. Também não repete exceções marcadas com
 * {@link SemRetry} (por exemplo, violação de restrição no PostgreSQL), procuradas na cadeia de causas.
 */
public final class PoliticaRetry implements Predicate {

    private final int retryMax;

    /**
     * Política com o número máximo de retentativas.
     *
     * @param retryMax retentativas depois da primeira tentativa ({@code 0} desliga o retry)
     * @throws IllegalArgumentException se {@code retryMax} for negativo
     */
    public PoliticaRetry(int retryMax) {
        if (retryMax < 0) {
            throw new IllegalArgumentException("retryMax deve ser ≥ 0: " + retryMax);
        }
        this.retryMax = retryMax;
    }

    /** Chamado com o contador já incrementado para a retentativa que está para acontecer (1, 2, ...). */
    @Override
    public boolean matches(Exchange troca) {
        if (troca.getMessage().getHeader(EncaminhadorDlq.HEADER_DLQ_ID) != null) {
            return false;
        }
        Throwable erro = troca.getException() != null
                ? troca.getException() : troca.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);
        if (semRetry(erro)) {
            return false;
        }
        Integer contador = troca.getMessage().getHeader(Exchange.REDELIVERY_COUNTER, Integer.class);
        return (contador == null ? 1 : contador) <= retryMax;
    }

    /** Se alguma exceção da cadeia de causas é {@link SemRetry}. */
    static boolean semRetry(Throwable erro) {
        for (Throwable t = erro; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SemRetry) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "PoliticaRetry[retryMax=" + retryMax + "]";
    }
}
