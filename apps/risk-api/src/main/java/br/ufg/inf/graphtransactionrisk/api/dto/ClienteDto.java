package br.ufg.inf.graphtransactionrisk.api.dto;

import br.ufg.inf.graphtransactionrisk.api.modelo.Cliente;
import java.time.Instant;

/** Resposta de consulta de cliente. */
public final class ClienteDto {

    private ClienteDto() { }

    /**
     * Cliente como a API o devolve.
     *
     * @param id        UUID canônico
     * @param pgId      id no PostgreSQL, nulo se ainda não sincronizado
     * @param name      nome
     * @param document  documento
     * @param createdAt data de criação
     */
    public record Resposta(String id, Long pgId, String name, String document, Instant createdAt) {
        /**
         * Converte o nó do grafo.
         *
         * @param c cliente do grafo
         * @return a resposta correspondente
         */
        public static Resposta de(Cliente c) {
            return new Resposta(c.getId(), c.getPgId(), c.getName(), c.getDocument(), c.getCreatedAt());
        }
    }
}
