package br.ufg.inf.graphtransactionrisk.integrador.falhas;

/**
 * Publica o envelope de falha (JSON, ver {@link EnvelopeDlq}) no canal {@code spd.dlq}.
 *
 * <p>Não reutiliza o {@code PublicadorRedis} do módulo common porque ele só publica
 * {@code CrudOperation}; o envelope da DLQ tem outro formato.
 */
@FunctionalInterface
public interface PublicadorDlq {

    /**
     * Publica e espera a confirmação do Redis (com tempo limite).
     *
     * @param envelopeJson o {@link EnvelopeDlq} em JSON ({@link EnvelopeDlq#paraJson()})
     * @throws RuntimeException se a publicação falhar; quem chama registra e segue
     */
    void publicar(String envelopeJson);
}
