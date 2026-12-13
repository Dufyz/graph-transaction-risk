package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.UUID;

/** Dispositivo no modelo canônico (docs/modelo-canonico.md); {@code os} é opcional. *
 * @param id          UUID canônico
 * @param fingerprint identificador do dispositivo (único)
 * @param os          sistema operacional, ou {@code null}
 * @param firstSeenAt primeira vez visto
 */
public record Device(UUID id, String fingerprint, String os, Instant firstSeenAt) {
}
