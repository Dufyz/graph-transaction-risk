package br.ufg.inf.graphtransactionrisk.common.evento;

import com.google.gson.annotations.SerializedName;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Evento de operação CRUD: o envelope descrito em docs/esquema-eventos.md.
 *
 * <p>Eventos do desktop ({@link Source#DESKTOP}) trazem o ID do PostgreSQL em {@code payload.pgId};
 * eventos da API ({@link Source#API}) trazem o UUID canônico em {@code payload.canonicalId}.
 *
 * <p>Crie eventos pelas fábricas {@link #doDesktop(String, String, Number, Map)},
 * {@link #doDesktop(UUID, Instant, String, String, Number, Map)} e
 * {@link #daApi(String, String, String, UUID, Map)}, e converta de e para JSON com
 * {@link JsonEventos}.
 *
 * @param eventId       identificador único do evento; o integrador o usa para descartar repetições
 * @param eventType     tipo do evento, {@code <entidade>.<ação>} (ex.: {@code customer.created})
 * @param entityType    nome canônico da entidade (ex.: {@code Customer})
 * @param schemaVersion versão do envelope; as fábricas usam {@link #SCHEMA_VERSION}
 * @param occurredAt    quando a operação aconteceu na origem; usado no controle de ordem
 * @param source        quem publicou o evento
 * @param correlationId liga eventos relacionados (ex.: a transação e a sua decisão)
 * @param payload       identificador da entidade e seus campos
 */
public record CrudOperation(
        UUID eventId,
        String eventType,
        String entityType,
        int schemaVersion,
        Instant occurredAt,
        Source source,
        UUID correlationId,
        Payload payload) {

    /** Versão atual do envelope. O integrador rejeita eventos com outra versão. */
    public static final int SCHEMA_VERSION = 1;

    /** Origem do evento; serializada em minúsculas ({@code "desktop"}, {@code "api"}). */
    public enum Source {
        /** Backoffice desktop; o evento traz {@code payload.pgId}. */
        @SerializedName("desktop") DESKTOP,
        /** risk-api; o evento traz {@code payload.canonicalId}. */
        @SerializedName("api") API
    }

    /**
     * Conteúdo do evento.
     *
     * @param pgId        ID no PostgreSQL (eventos do desktop; ausente em {@code account_device.*})
     * @param canonicalId UUID canônico (eventos da API)
     * @param data        campos da entidade; vazio em eventos de exclusão
     */
    public record Payload(Long pgId, String canonicalId, Map<String, Object> data) {
        /** {@code data} nulo vira mapa vazio. */
        public Payload {
            data = data == null ? Map.of() : data;
        }
    }

    /**
     * Valida os campos obrigatórios do envelope.
     *
     * @throws IllegalArgumentException se algum campo, exceto {@code schemaVersion}, for nulo, ou se
     *                                  {@code eventType} ou {@code entityType} estiverem em branco;
     *                                  a mensagem cita o campo
     */
    public CrudOperation {
        exigir(eventId != null, "eventId");
        exigir(eventType != null && !eventType.isBlank(), "eventType");
        exigir(entityType != null && !entityType.isBlank(), "entityType");
        exigir(occurredAt != null, "occurredAt");
        exigir(source != null, "source");
        exigir(correlationId != null, "correlationId");
        exigir(payload != null, "payload");
    }

    /**
     * Evento do desktop com eventId, data e correlationId novos.
     *
     * @param eventType  tipo do evento (ex.: {@code account.created})
     * @param entityType nome canônico da entidade (ex.: {@code Account})
     * @param pgId       ID no PostgreSQL, guardado como {@code Long}; {@code null} em
     *                   {@code account_device.*}
     * @param data       campos da entidade; {@code null} vira mapa vazio
     * @return evento com {@code source} {@code DESKTOP} e {@code schemaVersion}
     *         {@value #SCHEMA_VERSION}
     */
    public static CrudOperation doDesktop(String eventType, String entityType, Number pgId,
                                          Map<String, Object> data) {
        return doDesktop(UUID.randomUUID(), Instant.now(), eventType, entityType, pgId, data);
    }

    /**
     * Evento do desktop preservando eventId e data já gerados (ex.: pelo repositório genérico). O
     * {@code correlationId} é novo.
     *
     * @param eventId    identificador já gerado
     * @param occurredAt momento já registrado da operação
     * @param eventType  tipo do evento
     * @param entityType nome canônico da entidade
     * @param pgId       ID no PostgreSQL, ou {@code null}
     * @param data       campos da entidade; {@code null} vira mapa vazio
     * @return evento com {@code source} {@code DESKTOP}
     */
    public static CrudOperation doDesktop(UUID eventId, Instant occurredAt, String eventType,
                                          String entityType, Number pgId, Map<String, Object> data) {
        return new CrudOperation(eventId, eventType, entityType, SCHEMA_VERSION, occurredAt,
                Source.DESKTOP, UUID.randomUUID(),
                new Payload(pgId == null ? null : pgId.longValue(), null, data));
    }

    /**
     * Evento da API (por exemplo, {@code transaction.decided}); o UUID canônico identifica a entidade.
     *
     * @param eventType     tipo do evento
     * @param entityType    nome canônico da entidade
     * @param canonicalId   UUID canônico da entidade, em texto
     * @param correlationId correlação com outros eventos (obrigatório)
     * @param data          campos da entidade; {@code null} vira mapa vazio
     * @return evento com {@code eventId} novo, {@code occurredAt} igual a agora e {@code source}
     *         {@code API}
     */
    public static CrudOperation daApi(String eventType, String entityType, String canonicalId,
                                      UUID correlationId, Map<String, Object> data) {
        return new CrudOperation(UUID.randomUUID(), eventType, entityType, SCHEMA_VERSION,
                Instant.now(), Source.API, correlationId, new Payload(null, canonicalId, data));
    }

    private static void exigir(boolean condicao, String campo) {
        if (!condicao) {
            throw new IllegalArgumentException("Campo obrigatório ausente ou inválido: " + campo);
        }
    }
}