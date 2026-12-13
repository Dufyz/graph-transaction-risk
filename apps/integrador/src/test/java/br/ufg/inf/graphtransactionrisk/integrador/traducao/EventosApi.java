package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Eventos da API ({@code spd.neo.events}) no formato assumido para os cadastros da API: UUID em
 * {@code payload.canonicalId} e chaves estrangeiras em UUID com os nomes do desktop sem o sufixo
 * {@code PgId} ({@code customerId}, {@code originAccountId}...).
 */
public final class EventosApi {

    public static final Instant MOMENTO = Instant.parse("2026-11-27T15:10:00Z");

    public static final UUID CLIENTE = UUID.fromString("6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0");
    public static final UUID CONTA_A = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    public static final UUID CONTA_B = UUID.fromString("a8098c1a-f86e-41d0-8c40-d3f1e2b4c5a6");
    public static final UUID DISPOSITIVO = UUID.fromString("c9bf9e57-1685-4c89-bafb-ff5af830be8a");
    public static final UUID TRANSACAO = UUID.fromString("1e2d3c4b-5a69-4788-9a0b-c1d2e3f4a5b6");

    private EventosApi() {
    }

    /** Evento da API com eventId novo, no {@link #MOMENTO}. */
    public static CrudOperation evento(String eventType, String entityType, UUID canonicalId, Map<String, Object> data) {
        return evento(UUID.randomUUID(), MOMENTO, eventType, entityType, canonicalId, data);
    }

    public static CrudOperation evento(UUID eventId, Instant occurredAt, String eventType, String entityType,
                                       UUID canonicalId, Map<String, Object> data) {
        return new CrudOperation(eventId, eventType, entityType, CrudOperation.SCHEMA_VERSION, occurredAt,
                CrudOperation.Source.API, UUID.randomUUID(),
                new CrudOperation.Payload(null, canonicalId == null ? null : canonicalId.toString(), data));
    }

    public static Map<String, Object> endereco() {
        return Eventos.dados("street", "Rua 10", "number", "250", "city", "Goiânia", "state", "GO",
                "zipCode", "74000-000");
    }

    /** Cliente com endereço. */
    public static Map<String, Object> cliente() {
        return Eventos.dados("name", "Maria Souza", "document", "12345678901", "createdAt", "2026-11-27T15:10:00Z",
                "address", endereco());
    }

    public static Map<String, Object> clienteSemEndereco() {
        Map<String, Object> dados = new LinkedHashMap<>(cliente());
        dados.remove("address");
        return dados;
    }

    public static Map<String, Object> conta(UUID titular, String numero) {
        return Eventos.dados("customerId", titular.toString(), "number", numero, "status", "ATIVA",
                "openedAt", "2026-11-27T15:11:00Z");
    }

    public static Map<String, Object> dispositivo() {
        return Eventos.dados("fingerprint", "fp-api", "os", "iOS 19", "firstSeenAt", "2026-11-27T15:00:00Z");
    }

    public static Map<String, Object> uso(UUID conta, UUID dispositivo) {
        return Eventos.dados("accountId", conta.toString(), "deviceId", dispositivo.toString(),
                "firstSeen", "2026-11-27T15:00:00Z", "lastSeen", "2026-11-27T15:12:00Z");
    }

    public static Map<String, Object> transacao(UUID origem, UUID destino, UUID dispositivo) {
        Map<String, Object> dados = Eventos.dados("originAccountId", origem.toString(),
                "destinationAccountId", destino.toString(), "amount", "5200.00", "currency", "BRL",
                "timestamp", "2026-11-27T15:11:58Z", "channel", "app");
        if (dispositivo != null) {
            dados.put("deviceId", dispositivo.toString());
        }
        return dados;
    }

    /** {@code payload.data} de {@code transaction.decided}; {@code rules} só entra se não for nulo. */
    public static Map<String, Object> decisao(int score, String decisao, Instant avaliadaEm, List<String> regras) {
        Map<String, Object> dados = Eventos.dados("score", score, "decision", decisao,
                "evaluatedAt", avaliadaEm.toString());
        if (regras != null) {
            dados.put("rules", regras);
        }
        return dados;
    }
}
