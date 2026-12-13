package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.UUID;

/**
 * Uso de um dispositivo por uma conta (relação N:M, docs/modelo-canonico.md). Chave:
 * ({@code accountId}, {@code deviceId}); não tem ID próprio. Em desvínculos as datas podem faltar.
 *
 * @param accountId {@code Account.id}
 * @param deviceId  {@code Device.id}
 * @param firstSeen primeiro uso da conta no dispositivo
 * @param lastSeen  último uso
 */
public record AccountDevice(UUID accountId, UUID deviceId, Instant firstSeen, Instant lastSeen) {
}
