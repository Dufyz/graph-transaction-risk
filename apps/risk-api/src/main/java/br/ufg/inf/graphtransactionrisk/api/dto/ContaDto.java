package br.ufg.inf.graphtransactionrisk.api.dto;

import br.ufg.inf.graphtransactionrisk.api.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.api.modelo.StatusConta;
import java.time.Instant;

/** Resposta de consulta de conta. */
public final class ContaDto {

    private ContaDto() { }

    /**
     * Conta como a API a devolve.
     *
     * @param id       UUID canônico
     * @param pgId     id no PostgreSQL, nulo se ainda não sincronizada
     * @param number   número da conta
     * @param status   situação da conta
     * @param openedAt data de abertura
     */
    public record Resposta(String id, Long pgId, String number, StatusConta status, Instant openedAt) {
        /**
         * Converte o nó do grafo.
         *
         * @param c conta do grafo
         * @return a resposta correspondente
         */
        public static Resposta de(Conta c) {
            return new Resposta(c.getId(), c.getPgId(), c.getNumber(), c.getStatus(), c.getOpenedAt());
        }
    }
}
