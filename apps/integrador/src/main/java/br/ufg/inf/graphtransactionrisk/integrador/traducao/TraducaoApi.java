package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import java.time.Instant;
import java.util.UUID;

/**
 * Resultado do primeiro passo de um {@link TradutorApi}.
 *
 * @param acao        {@code INSERIR} (created, linked), {@code ATUALIZAR} (updated) ou {@code EXCLUIR}
 *                    (deleted, unlinked)
 * @param entityType  nome canônico da entidade
 * @param canonicalId UUID da entidade ({@code payload.canonicalId}); {@code null} em {@code AccountDevice}
 * @param occurredAt  {@code occurredAt} do evento
 * @param entidade    entidade canônica (em exclusões, só os identificadores vêm preenchidos)
 * @param <T>         tipo da entidade canônica
 */
public record TraducaoApi<T>(Acao acao, String entityType, UUID canonicalId, Instant occurredAt, T entidade) {
}
