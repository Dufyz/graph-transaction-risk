package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Evento gerado por uma alteração no desktop, antes de virar o envelope do {@code common}.
 *
 * @param eventId identificador único, usado pelo integrador para descartar repetições
 * @param occurredAt momento da alteração
 * @param tipoEvento tipo do evento, por exemplo {@code account.created}
 * @param entidade tipo da entidade, por exemplo {@code Account}
 * @param pgId ID da entidade no PostgreSQL, ou {@code null}
 * @param dados campos da entidade
 */
public record EventoCrud(UUID eventId, Instant occurredAt, String tipoEvento, String entidade, Object pgId,
                         Map<String, Object> dados) {

    /**
     * Cria um evento com identificador novo e o momento atual.
     *
     * @param tipoEvento tipo do evento
     * @param entidade tipo da entidade
     * @param pgId ID da entidade no PostgreSQL, ou {@code null}
     * @param dados campos da entidade
     * @return o evento
     */
    public static EventoCrud novo(String tipoEvento, String entidade, Object pgId, Map<String, Object> dados) {
        return new EventoCrud(UUID.randomUUID(), Instant.now(), tipoEvento, entidade, pgId, dados);
    }
}
