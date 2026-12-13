package br.ufg.inf.graphtransactionrisk.api.dto;

import br.ufg.inf.graphtransactionrisk.api.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.api.modelo.Transacao;
import java.time.Instant;

/** Resposta de consulta de transação. */
public final class TransacaoDto {

    private TransacaoDto() { }

    /**
     * Transação como a API a devolve; score e decisão são nulos até a avaliação.
     *
     * @param id             UUID canônico
     * @param pgId           id no PostgreSQL, nulo se ainda não sincronizada
     * @param amount         valor
     * @param currency       moeda
     * @param timestamp      momento da transação
     * @param channel        canal
     * @param score          score de risco (0 a 100)
     * @param decision       decisão de risco
     * @param evaluatedAt    momento da avaliação
     * @param contaOrigemId  id da conta de origem
     * @param contaDestinoId id da conta de destino
     */
    public record Resposta(String id, Long pgId, Double amount, String currency, Instant timestamp,
            String channel, Integer score, Decisao decision, Instant evaluatedAt,
            String contaOrigemId, String contaDestinoId) {
        /**
         * Converte o nó do grafo.
         *
         * @param t transação do grafo
         * @return a resposta correspondente
         */
        public static Resposta de(Transacao t) {
            return new Resposta(t.getId(), t.getPgId(), t.getAmount(), t.getCurrency(), t.getTimestamp(),
                    t.getChannel(), t.getScore(), t.getDecision(), t.getEvaluatedAt(),
                    t.getOrigem() == null ? null : t.getOrigem().getId(),
                    t.getDestino() == null ? null : t.getDestino().getId());
        }
    }
}
