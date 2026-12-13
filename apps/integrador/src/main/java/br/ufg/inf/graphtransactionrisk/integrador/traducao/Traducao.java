package br.ufg.inf.graphtransactionrisk.integrador.traducao;

/**
 * Resultado do primeiro passo da tradução: a entidade canônica e o que fazer com ela.
 *
 * @param acao       gravar (created, updated, linked) ou remover (deleted, unlinked)
 * @param entityType nome canônico da entidade
 * @param pgId       ID no PostgreSQL; {@code null} em {@code AccountDevice}, que não tem ID próprio.
 *                   O modelo canônico não guarda o {@code pgId}, mas o nó do grafo guarda.
 * @param entidade   entidade canônica (em remoções, só os identificadores vêm preenchidos)
 * @param <T>        tipo da entidade canônica
 */
public record Traducao<T>(Acao acao, String entityType, Long pgId, T entidade) {

    /** O que o evento do desktop pede para o grafo. */
    public enum Acao {
        /** {@code *.created}, {@code *.updated} e {@code account_device.linked}: upsert ({@code MERGE}). */
        GRAVAR,
        /** {@code *.deleted} e {@code account_device.unlinked}: remove o nó ou o relacionamento. */
        REMOVER
    }
}
