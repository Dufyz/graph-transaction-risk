package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * O que um evento traduzido vai gravar no Neo4j. {@code pgId} nulo (AccountDevice) significa
 * escrita sem o controle de ordem por {@code last_occurred_at}.
 *
 * @param eventId    {@code eventId} do envelope
 * @param eventType  {@code eventType} do envelope
 * @param entityType nome canônico da entidade
 * @param pgId       ID no PostgreSQL; {@code null} em {@code AccountDevice}
 * @param occurredAt {@code occurredAt} do envelope, comparado com {@code last_occurred_at}
 * @param comandos   comandos Cypher, executados em uma única transação
 */
public record EscritaPlanejada(UUID eventId, String eventType, String entityType, Long pgId,
                               Instant occurredAt, List<ComandoNeo4j> comandos) {

    /** Copia a lista de comandos (imutável). */
    public EscritaPlanejada {
        comandos = List.copyOf(comandos);
    }
}
