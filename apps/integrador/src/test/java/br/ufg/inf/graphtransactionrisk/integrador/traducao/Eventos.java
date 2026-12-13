package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Eventos do desktop no formato de {@code ConversoresEvento} (datas em texto, IDs Long). */
public final class Eventos {

    public static final Instant MOMENTO = Instant.parse("2026-11-27T14:03:22Z");

    private Eventos() {
    }

    public static CrudOperation evento(String eventType, String entityType, Long pgId, Map<String, Object> data) {
        return CrudOperation.doDesktop(UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7"), MOMENTO,
                eventType, entityType, pgId, data);
    }

    public static Map<String, Object> dados(Object... paresChaveValor) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        for (int i = 0; i < paresChaveValor.length; i += 2) {
            mapa.put((String) paresChaveValor[i], paresChaveValor[i + 1]);
        }
        return mapa;
    }

    public static Map<String, Object> cliente() {
        return dados("name", "Ana Souza", "document", "123.456.789-00", "createdAt", "2026-11-01T10:00:00Z");
    }

    public static Map<String, Object> conta() {
        return dados("customerPgId", 7L, "number", "0001-23456-7", "status", "ATIVA",
                "openedAt", "2026-11-27T14:03:00Z");
    }

    public static Map<String, Object> dispositivo() {
        return dados("fingerprint", "fp-abc", "os", "Android 15", "firstSeenAt", "2026-11-20T08:00:00Z");
    }

    public static Map<String, Object> uso() {
        return dados("accountPgId", 42L, "devicePgId", 13L,
                "firstSeen", "2026-11-20T08:00:00Z", "lastSeen", "2026-11-27T14:00:00Z");
    }

    public static Map<String, Object> transacao() {
        return dados("originAccountPgId", 42L, "destinationAccountPgId", 57L, "devicePgId", 13L,
                "amount", "5200.00", "currency", "BRL", "timestamp", "2026-11-27T14:04:58Z", "channel", "app");
    }

    public static Map<String, Object> revisao() {
        return dados("decision", "BLOQUEAR", "reviewedAt", "2026-11-28T10:00:00Z");
    }
}
