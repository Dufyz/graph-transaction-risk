package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Transação no modelo canônico (docs/modelo-canonico.md). {@code amount} é decimal exato (no JSON
 * e no Cypher, texto); {@code deviceId} é opcional.
 *
 * @param id                   UUID canônico
 * @param originAccountId      conta de origem
 * @param destinationAccountId conta de destino
 * @param amount               valor
 * @param currency             moeda ISO-4217 (3 letras)
 * @param timestamp            momento da transação
 * @param channel              canal (app, web...)
 * @param deviceId             dispositivo usado, ou {@code null}
 */
public record Transaction(UUID id, UUID originAccountId, UUID destinationAccountId, BigDecimal amount,
                          String currency, Instant timestamp, String channel, UUID deviceId) {
}
