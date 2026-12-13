package br.ufg.inf.graphtransactionrisk.common.evento;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Formato JSON dos eventos ({@link JsonEventos}) e contrato com os exemplos do esquema de eventos. */
class JsonEventosTest {

    private static final UUID EVENT_ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final UUID CORRELACAO = UUID.fromString("3f1d2a64-8b0e-4c5a-9e7f-1a2b3c4d5e6f");
    private static final Instant AGORA = Instant.parse("2026-11-27T14:03:22Z");

    /** Envelope válido de um evento do desktop, sem a chave {@code eventType} (os testes a acrescentam). */
    private static final String ENVELOPE_SEM_TIPO = """
            "eventId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
            "entityType": "Account",
            "schemaVersion": 1,
            "occurredAt": "2026-11-27T14:03:22Z",
            "source": "desktop",
            "correlationId": "3f1d2a64-8b0e-4c5a-9e7f-1a2b3c4d5e6f",
            "payload": {"pgId": 42}
            """;

    private static CrudOperation comDados(Map<String, Object> dados) {
        return CrudOperation.doDesktop(EVENT_ID, AGORA, "transaction.created", "Transaction", 99L, dados);
    }

    private static CrudOperation idaEVolta(CrudOperation evento) {
        return JsonEventos.deJson(JsonEventos.paraJson(evento));
    }

    private static JsonObject comoObjeto(CrudOperation evento) {
        return JsonParser.parseString(JsonEventos.paraJson(evento)).getAsJsonObject();
    }

    private static String recurso(String caminho) throws IOException {
        try (InputStream in = JsonEventosTest.class.getResourceAsStream(caminho)) {
            assertNotNull(in, "recurso de teste não encontrado: " + caminho);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ---- datas ----------------------------------------------------------------------------

    @Test
    void instant_e_serializado_em_iso_8601_utc_com_Z_e_lido_de_volta_igual() {
        Instant comMilissegundos = Instant.parse("2026-11-27T14:05:10.250Z");
        CrudOperation evento = CrudOperation.doDesktop(EVENT_ID, comMilissegundos, "a.b", "A", 1L, Map.of());

        assertEquals("2026-11-27T14:05:10.250Z", comoObjeto(evento).get("occurredAt").getAsString());
        assertEquals(comMilissegundos, idaEVolta(evento).occurredAt());
    }

    @Test
    void instant_criado_em_outro_fuso_sai_em_utc() {
        Instant brasilia = OffsetDateTime.of(2026, 11, 27, 11, 3, 22, 0, ZoneOffset.ofHours(-3)).toInstant();
        CrudOperation evento = CrudOperation.doDesktop(EVENT_ID, brasilia, "a.b", "A", 1L, Map.of());

        assertEquals("2026-11-27T14:03:22Z", comoObjeto(evento).get("occurredAt").getAsString());
    }

    @Test
    void instant_dentro_de_data_vira_texto_iso_8601() {
        CrudOperation evento = comDados(Map.of("openedAt", AGORA));

        assertEquals("2026-11-27T14:03:22Z",
                comoObjeto(evento).getAsJsonObject("payload").getAsJsonObject("data").get("openedAt").getAsString());
        // na volta, data é Map<String, Object>: o Instant chega como String
        assertEquals("2026-11-27T14:03:22Z", idaEVolta(evento).payload().data().get("openedAt"));
    }

    // ---- source ---------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(CrudOperation.Source.class)
    void source_e_serializado_em_minusculas_e_lido_de_volta(CrudOperation.Source source) {
        CrudOperation evento = new CrudOperation(EVENT_ID, "a.b", "A", 1, AGORA, source, CORRELACAO,
                new CrudOperation.Payload(null, null, Map.of()));

        String esperado = source == CrudOperation.Source.DESKTOP ? "desktop" : "api";
        assertEquals(esperado, comoObjeto(evento).get("source").getAsString());
        assertEquals(source, idaEVolta(evento).source());
    }

    // ---- números --------------------------------------------------------------------------

    @Test
    void inteiros_voltam_como_Long_e_decimais_como_Double() {
        Map<String, Object> dados = new LinkedHashMap<>();
        dados.put("inteiroLong", 7L);
        dados.put("inteiroInt", 3);
        dados.put("decimal", 0.85);

        Map<String, Object> lido = idaEVolta(comDados(dados)).payload().data();

        assertEquals(7L, assertInstanceOf(Long.class, lido.get("inteiroLong")));
        assertEquals(3L, assertInstanceOf(Long.class, lido.get("inteiroInt")));
        assertEquals(0.85, assertInstanceOf(Double.class, lido.get("decimal")));
    }

    @Test
    void long_grande_nao_perde_precisao() {
        long acimaDoLimiteDoDouble = 9_007_199_254_740_993L; // 2^53 + 1, não representável em double

        Object lido = idaEVolta(comDados(Map.of("grande", acimaDoLimiteDoDouble))).payload().data().get("grande");

        assertEquals(acimaDoLimiteDoDouble, lido);
    }

    @Test
    void amount_como_texto_nao_perde_precisao() {
        CrudOperation evento = comDados(Map.of("amount", "5200.00", "currency", "BRL"));

        assertEquals("\"5200.00\"",
                comoObjeto(evento).getAsJsonObject("payload").getAsJsonObject("data").get("amount").toString());
        assertEquals("5200.00", idaEVolta(evento).payload().data().get("amount"));
    }

    @Test
    void amount_como_numero_perderia_os_zeros_decimais() {
        // documenta por que o modelo canônico usa texto em amount: 5200.00 como número volta 5200.0
        Object lido = idaEVolta(comDados(Map.of("amount", 5200.00))).payload().data().get("amount");

        assertEquals(5200.0, lido);
        assertEquals("5200.0", lido.toString());
    }

    // ---- texto ----------------------------------------------------------------------------

    @Test
    void acentos_e_caracteres_html_nao_sao_escapados_e_voltam_sem_perda() {
        String nome = "João & Conceição <Ltda> 'açaí' = ç";
        CrudOperation evento = comDados(Map.of("name", nome));

        String json = JsonEventos.paraJson(evento);

        assertTrue(json.contains(nome), json);
        assertFalse(json.contains("\\u"), "não deveria haver escapes \\uXXXX: " + json);
        assertEquals(nome, JsonEventos.deJson(json).payload().data().get("name"));
        assertEquals(evento, JsonEventos.deJson(json));
    }

    @Test
    void listas_em_data_voltam_como_listas() {
        CrudOperation evento = comDados(Map.of("rules", List.of("VALOR_ALTO", "CICLO")));

        assertEquals(List.of("VALOR_ALTO", "CICLO"), idaEVolta(evento).payload().data().get("rules"));
    }

    // ---- contrato com o esquema de eventos ------------------------------------------------

    @Test
    void le_o_exemplo_account_created_do_desktop() throws IOException {
        CrudOperation evento = JsonEventos.deJson(recurso("/eventos/account-created.json"));

        assertEquals(EVENT_ID, evento.eventId());
        assertEquals("account.created", evento.eventType());
        assertEquals("Account", evento.entityType());
        assertEquals(1, evento.schemaVersion());
        assertEquals(Instant.parse("2026-11-27T14:03:22Z"), evento.occurredAt());
        assertEquals(CrudOperation.Source.DESKTOP, evento.source());
        assertEquals(CORRELACAO, evento.correlationId());

        assertEquals(42L, evento.payload().pgId());
        assertNull(evento.payload().canonicalId());
        assertEquals(Map.of(
                "customerPgId", 7L,
                "number", "0001-23456-7",
                "status", "ATIVA",
                "openedAt", "2026-11-27T14:03:20Z"), evento.payload().data());
    }

    @Test
    void le_o_exemplo_transaction_decided_da_api() throws IOException {
        CrudOperation evento = JsonEventos.deJson(recurso("/eventos/transaction-decided.json"));

        assertEquals(UUID.fromString("b2a1c3d4-5e6f-4a7b-8c9d-0e1f2a3b4c5d"), evento.eventId());
        assertEquals("transaction.decided", evento.eventType());
        assertEquals("RiskDecision", evento.entityType());
        assertEquals(1, evento.schemaVersion());
        assertEquals(Instant.parse("2026-11-27T14:05:10.250Z"), evento.occurredAt());
        assertEquals(CrudOperation.Source.API, evento.source());
        assertEquals(CORRELACAO, evento.correlationId());

        assertNull(evento.payload().pgId());
        assertEquals("9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33", evento.payload().canonicalId());
        assertEquals(Map.of(
                "score", 70L,
                "decision", "BLOQUEAR",
                "evaluatedAt", "2026-11-27T14:05:10.200Z",
                "rules", List.of("VALOR_ALTO", "CICLO")), evento.payload().data());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/eventos/account-created.json", "/eventos/transaction-decided.json"})
    void reescrever_o_exemplo_produz_o_mesmo_json(String caminho) throws IOException {
        String original = recurso(caminho);

        JsonElement reescrito = JsonParser.parseString(JsonEventos.paraJson(JsonEventos.deJson(original)));

        assertEquals(JsonParser.parseString(original), reescrito);
    }

    // ---- leitura de JSON inválido (comportamento atual do Gson 2.11) ----------------------

    @Test
    void json_malformado_lanca_JsonSyntaxException() {
        assertThrows(JsonSyntaxException.class, () -> JsonEventos.deJson("{\"eventId\": "));
        assertThrows(JsonSyntaxException.class, () -> JsonEventos.deJson("{nao e json"));
        assertThrows(JsonSyntaxException.class, () -> JsonEventos.deJson("[1, 2]"));
    }

    @Test
    void json_sem_campo_obrigatorio_lanca_RuntimeException_com_IllegalArgumentException_como_causa() {
        // o Gson chama o construtor do record e embrulha a exceção da validação
        RuntimeException erro = assertThrows(RuntimeException.class,
                () -> JsonEventos.deJson("{" + ENVELOPE_SEM_TIPO + "}"));

        assertEquals(RuntimeException.class, erro.getClass());
        IllegalArgumentException causa = assertInstanceOf(IllegalArgumentException.class, erro.getCause());
        assertTrue(causa.getMessage().endsWith(": eventType"), causa.getMessage());
    }

    @Test
    void source_desconhecido_vira_nulo_e_e_rejeitado() {
        String json = "{\"eventType\": \"a.b\"," + ENVELOPE_SEM_TIPO.replace("\"desktop\"", "\"mobile\"") + "}";

        RuntimeException erro = assertThrows(RuntimeException.class, () -> JsonEventos.deJson(json));

        IllegalArgumentException causa = assertInstanceOf(IllegalArgumentException.class, erro.getCause());
        assertTrue(causa.getMessage().endsWith(": source"), causa.getMessage());
    }

    @Test
    void occurredAt_invalido_lanca_DateTimeParseException() {
        String json = "{\"eventType\": \"a.b\"," + ENVELOPE_SEM_TIPO.replace("2026-11-27T14:03:22Z", "ontem") + "}";

        assertThrows(DateTimeParseException.class, () -> JsonEventos.deJson(json));
    }

    @Test
    void json_sem_schemaVersion_e_aceito_com_versao_0() {
        String json = "{\"eventType\": \"a.b\"," + ENVELOPE_SEM_TIPO.replace("\"schemaVersion\": 1,", "") + "}";

        assertEquals(0, JsonEventos.deJson(json).schemaVersion());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void json_vazio_ou_null_devolve_null_sem_excecao(String json) {
        assertNull(JsonEventos.deJson(json));
    }

    @Test
    void campos_desconhecidos_sao_ignorados() {
        String json = "{\"eventType\": \"a.b\", \"extra\": true," + ENVELOPE_SEM_TIPO + "}";

        assertEquals("a.b", JsonEventos.deJson(json).eventType());
    }
}
