package br.ufg.inf.graphtransactionrisk.api.dto;

import br.ufg.inf.graphtransactionrisk.api.modelo.Dispositivo;
import java.time.Instant;

/** Resposta de consulta de dispositivo. */
public final class DispositivoDto {

    private DispositivoDto() { }

    /**
     * Dispositivo como a API o devolve.
     *
     * @param id          UUID canônico
     * @param pgId        id no PostgreSQL, nulo se ainda não sincronizado
     * @param fingerprint impressão digital; nula em dispositivos "esboço"
     * @param os          sistema operacional
     * @param firstSeenAt data do primeiro uso
     */
    public record Resposta(String id, Long pgId, String fingerprint, String os, Instant firstSeenAt) {
        /**
         * Converte o nó do grafo.
         *
         * @param d dispositivo do grafo
         * @return a resposta correspondente
         */
        public static Resposta de(Dispositivo d) {
            return new Resposta(d.getId(), d.getPgId(), d.getFingerprint(), d.getOs(), d.getFirstSeenAt());
        }
    }
}
