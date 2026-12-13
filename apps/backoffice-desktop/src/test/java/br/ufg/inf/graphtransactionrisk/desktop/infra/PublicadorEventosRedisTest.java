package br.ufg.inf.graphtransactionrisk.desktop.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.EventoCrud;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublicadorEventosRedisTest {

    @TempDir
    Path pasta;

    @Test
    void montaOEnvelopeDoDesktopPreservandoIdEMomento() {
        UUID id = UUID.randomUUID();
        Instant momento = Instant.parse("2026-12-01T10:00:00Z");
        EventoCrud evento = new EventoCrud(id, momento, "transaction.reviewed", "RiskDecision", 1001L,
                Map.of("decision", "BLOQUEAR", "reviewedAt", "2026-12-01T10:00:00Z"));

        CrudOperation envelope = JsonEventos.deJson(JsonEventos.paraJson(PublicadorEventosRedis.envelope(evento)));

        assertEquals(id, envelope.eventId());
        assertEquals(momento, envelope.occurredAt());
        assertEquals(CrudOperation.Source.DESKTOP, envelope.source());
        assertEquals("transaction.reviewed", envelope.eventType());
        assertEquals("RiskDecision", envelope.entityType());
        assertEquals(1001L, envelope.payload().pgId());
        assertEquals("BLOQUEAR", envelope.payload().data().get("decision"));
    }

    @Test
    void eventoSemIdProprioVaiSemPgId() {
        EventoCrud evento = EventoCrud.novo("account_device.linked", "AccountDevice", null,
                Map.of("accountPgId", 1L, "devicePgId", 2L));

        assertNull(PublicadorEventosRedis.envelope(evento).payload().pgId());
    }

    @Test
    void redisPadraoEUriDoEnvOuDoAmbiente() throws Exception {
        assertEquals("redis://localhost:6379", ConfiguracaoRedis.carregar(Map.of(), pasta).uri());
        java.nio.file.Files.writeString(pasta.resolve(".env"), "REDIS_URI=redis://cache:6380\n");
        assertEquals("redis://cache:6380", ConfiguracaoRedis.carregar(Map.of(), pasta).uri());
        assertEquals("redis://outro:1",
                ConfiguracaoRedis.carregar(Map.of("REDIS_URI", "redis://outro:1"), pasta).uri());
    }
}
