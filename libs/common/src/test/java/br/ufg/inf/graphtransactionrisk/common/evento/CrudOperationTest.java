package br.ufg.inf.graphtransactionrisk.common.evento;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CrudOperationTest {

    private static final UUID EVENT_ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final Instant AGORA = Instant.parse("2026-11-27T14:03:22Z");
    private static final UUID CORRELACAO = UUID.fromString("3f1d2a64-8b0e-4c5a-9e7f-1a2b3c4d5e6f");
    private static final CrudOperation.Payload PAYLOAD = new CrudOperation.Payload(42L, null, Map.of());

    private static CrudOperation contaCriada() {
        Map<String, Object> dados = new LinkedHashMap<>();
        dados.put("customerPgId", 7L);
        dados.put("number", "0001-23456-7");
        dados.put("status", "ATIVA");
        return CrudOperation.doDesktop(EVENT_ID, AGORA, "account.created", "Account", 42L, dados);
    }

    @Test
    void json_segue_o_envelope_do_esquema_de_eventos() {
        JsonObject json = JsonParser.parseString(JsonEventos.paraJson(contaCriada())).getAsJsonObject();

        assertEquals("7c9e6679-7425-40de-944b-e07fc1f90ae7", json.get("eventId").getAsString());
        assertEquals("account.created", json.get("eventType").getAsString());
        assertEquals("Account", json.get("entityType").getAsString());
        assertEquals(1, json.get("schemaVersion").getAsInt());
        assertEquals("2026-11-27T14:03:22Z", json.get("occurredAt").getAsString());
        assertEquals("desktop", json.get("source").getAsString());
        assertTrue(json.has("correlationId"));

        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals(42, payload.get("pgId").getAsLong());
        assertFalse(payload.has("canonicalId"));
        assertEquals(7, payload.getAsJsonObject("data").get("customerPgId").getAsLong());
        assertEquals("0001-23456-7", payload.getAsJsonObject("data").get("number").getAsString());
    }

    @Test
    void serializa_e_desserializa_sem_perder_dados() {
        CrudOperation original = contaCriada();

        CrudOperation lido = JsonEventos.deJson(JsonEventos.paraJson(original));

        assertEquals(original, lido);
    }

    @Test
    void evento_sem_pgId_omite_o_campo() {
        CrudOperation vinculo = CrudOperation.doDesktop("account_device.unlinked", "AccountDevice", null,
                Map.of("accountPgId", 42L, "devicePgId", 9L));

        JsonObject payload = JsonParser.parseString(JsonEventos.paraJson(vinculo))
                .getAsJsonObject().getAsJsonObject("payload");

        assertFalse(payload.has("pgId"));
    }

    @Test
    void evento_de_exclusao_sem_dados_tem_data_vazio() {
        CrudOperation exclusao = CrudOperation.doDesktop("customer.deleted", "Customer", 7L, null);

        assertTrue(exclusao.payload().data().isEmpty());
    }

    @Test
    void evento_da_api_usa_canonicalId() {
        UUID correlacao = UUID.randomUUID();
        CrudOperation decisao = CrudOperation.daApi("transaction.decided", "RiskDecision",
                "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33", correlacao,
                Map.of("score", 87L, "decision", "BLOQUEAR"));

        JsonObject json = JsonParser.parseString(JsonEventos.paraJson(decisao)).getAsJsonObject();

        assertEquals("api", json.get("source").getAsString());
        assertEquals(correlacao.toString(), json.get("correlationId").getAsString());
        assertEquals("9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33",
                json.getAsJsonObject("payload").get("canonicalId").getAsString());
        assertFalse(json.getAsJsonObject("payload").has("pgId"));
    }

    @Test
    void rejeita_evento_sem_tipo() {
        assertThrows(IllegalArgumentException.class,
                () -> CrudOperation.doDesktop(" ", "Account", 1L, Map.of()));
    }

    @Test
    void doDesktop_aceita_pgId_Integer_e_guarda_Long() {
        CrudOperation evento = CrudOperation.doDesktop("account.created", "Account", Integer.valueOf(42), Map.of());

        assertInstanceOf(Long.class, evento.payload().pgId());
        assertEquals(42L, evento.payload().pgId());
    }

    @Test
    void payload_com_data_nulo_vira_mapa_vazio() {
        CrudOperation.Payload payload = new CrudOperation.Payload(42L, null, null);

        assertTrue(payload.data().isEmpty());
    }

    @Test
    void evento_da_api_com_data_nulo_tem_data_vazio_e_sem_pgId() {
        CrudOperation decisao = CrudOperation.daApi("transaction.decided", "RiskDecision",
                "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33", CORRELACAO, null);

        assertTrue(decisao.payload().data().isEmpty());
        assertNull(decisao.payload().pgId());
        assertEquals(CrudOperation.Source.API, decisao.source());
    }

    @Test
    void eventos_criados_em_sequencia_tem_eventId_e_correlationId_diferentes() {
        CrudOperation primeiro = CrudOperation.doDesktop("customer.created", "Customer", 1L, Map.of());
        CrudOperation segundo = CrudOperation.doDesktop("customer.created", "Customer", 1L, Map.of());

        assertNotEquals(primeiro.eventId(), segundo.eventId());
        assertNotEquals(primeiro.correlationId(), segundo.correlationId());
    }

    @Test
    void doDesktop_preserva_eventId_e_data_informados() {
        CrudOperation evento = contaCriada();

        assertEquals(EVENT_ID, evento.eventId());
        assertEquals(AGORA, evento.occurredAt());
        assertEquals(CrudOperation.Source.DESKTOP, evento.source());
    }

    @Test
    void schemaVersion_e_1() {
        assertEquals(1, CrudOperation.SCHEMA_VERSION);
        assertEquals(1, contaCriada().schemaVersion());
        assertEquals(1, CrudOperation.daApi("transaction.decided", "RiskDecision", "x", CORRELACAO, Map.of())
                .schemaVersion());
    }

    static Stream<Arguments> camposObrigatoriosInvalidos() {
        return Stream.of(
                caso("eventId nulo", "eventId",
                        () -> evento(null, "account.created", "Account", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("eventType nulo", "eventType",
                        () -> evento(EVENT_ID, null, "Account", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("eventType vazio", "eventType",
                        () -> evento(EVENT_ID, "", "Account", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("eventType em branco", "eventType",
                        () -> evento(EVENT_ID, " 	 ", "Account", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("entityType nulo", "entityType",
                        () -> evento(EVENT_ID, "account.created", null, AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("entityType vazio", "entityType",
                        () -> evento(EVENT_ID, "account.created", "", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("entityType em branco", "entityType",
                        () -> evento(EVENT_ID, "account.created", "   ", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("occurredAt nulo", "occurredAt",
                        () -> evento(EVENT_ID, "account.created", "Account", null, CrudOperation.Source.DESKTOP, CORRELACAO, PAYLOAD)),
                caso("source nulo", "source",
                        () -> evento(EVENT_ID, "account.created", "Account", AGORA, null, CORRELACAO, PAYLOAD)),
                caso("correlationId nulo", "correlationId",
                        () -> evento(EVENT_ID, "account.created", "Account", AGORA, CrudOperation.Source.DESKTOP, null, PAYLOAD)),
                caso("payload nulo", "payload",
                        () -> evento(EVENT_ID, "account.created", "Account", AGORA, CrudOperation.Source.DESKTOP, CORRELACAO, null)),
                caso("daApi sem correlationId", "correlationId",
                        () -> CrudOperation.daApi("transaction.decided", "RiskDecision", "x", null, Map.of())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("camposObrigatoriosInvalidos")
    void rejeita_evento_com_campo_obrigatorio_nulo_ou_em_branco(Executable criacao, String campo) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class, criacao);

        assertTrue(erro.getMessage().endsWith(": " + campo), erro.getMessage());
    }

    private static Arguments caso(String nome, String campo, Executable criacao) {
        return Arguments.of(Named.of(nome, criacao), campo);
    }

    private static CrudOperation evento(UUID eventId, String eventType, String entityType, Instant occurredAt,
                                        CrudOperation.Source source, UUID correlationId,
                                        CrudOperation.Payload payload) {
        return new CrudOperation(eventId, eventType, entityType, CrudOperation.SCHEMA_VERSION, occurredAt,
                source, correlationId, payload);
    }
}
