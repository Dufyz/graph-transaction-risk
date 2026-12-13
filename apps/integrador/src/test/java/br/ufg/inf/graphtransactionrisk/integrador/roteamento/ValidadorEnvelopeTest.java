package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValidadorEnvelopeTest {

    static final String VALIDO = JsonEventos.paraJson(
            Eventos.evento("customer.created", "Customer", 7L, Eventos.cliente()));

    @Test
    void json_valido_vira_crud_operation_com_headers() throws Exception {
        try (DefaultCamelContext camel = new DefaultCamelContext()) {
            Exchange troca = new DefaultExchange(camel);
            troca.getMessage().setBody(VALIDO);

            new ValidadorEnvelope().process(troca);

            CrudOperation evento = troca.getMessage().getBody(CrudOperation.class);
            assertEquals("customer.created", evento.eventType());
            assertEquals("7c9e6679-7425-40de-944b-e07fc1f90ae7", troca.getMessage().getHeader("eventId"));
            assertEquals("Customer", troca.getMessage().getHeader("entityType"));
            assertEquals("customer.created", troca.getMessage().getHeader("eventType"));
            assertEquals(VALIDO, troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "null", "{malformado", "[]", "42", "{}",
            "{\"eventId\":\"nao-e-uuid\"}"})
    void entradas_invalidas_viram_evento_invalido(String json) {
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(json));
        assertTrue(e.getMessage().startsWith("Evento inválido: "), e.getMessage());
    }

    @Test
    void corpo_nulo_e_invalido() {
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(null));
        assertTrue(e.getMessage().endsWith("Início do JSON: null"), e.getMessage());
        assertEquals("corpo vazio", e.motivo());
    }

    @Test
    void campo_obrigatorio_ausente_e_invalido_com_a_causa_na_mensagem() {
        String semEventId = VALIDO.replace("\"eventId\":\"7c9e6679-7425-40de-944b-e07fc1f90ae7\",", "");
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class,
                () -> ValidadorEnvelope.converter(semEventId));
        assertTrue(e.getMessage().contains("eventId"), e.getMessage());
    }

    @Test
    void occurred_at_invalido_e_invalido() {
        String json = VALIDO.replace("2026-11-27T14:03:22Z", "27/11/2026");
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(json));
        assertTrue(e.getMessage().contains("DateTimeParseException"), e.getMessage());
        Throwable raiz = e;
        while (raiz.getCause() != null) {
            raiz = raiz.getCause();
        }
        assertTrue(raiz instanceof DateTimeParseException);
    }

    @Test
    void source_desconhecido_e_invalido() {
        String json = VALIDO.replace("\"source\":\"desktop\"", "\"source\":\"planilha\"");
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(json));
        assertTrue(e.getMessage().contains("source"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void schema_version_diferente_de_1_e_invalido(int versao) {
        String json = VALIDO.replace("\"schemaVersion\":1", "\"schemaVersion\":" + versao);
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(json));
        assertTrue(e.getMessage().contains("schemaVersion " + versao), e.getMessage());
    }

    @Test
    void schema_version_ausente_vira_0_e_e_invalido() {
        String json = VALIDO.replace("\"schemaVersion\":1,", "");
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(json));
        assertTrue(e.getMessage().contains("schemaVersion 0"), e.getMessage());
    }

    @Test
    void mensagem_traz_so_os_200_primeiros_caracteres_do_json() {
        String longo = "{" + "x".repeat(1000);
        EventoInvalidoException e = assertThrows(EventoInvalidoException.class, () -> ValidadorEnvelope.converter(longo));
        assertTrue(e.getMessage().endsWith(longo.substring(0, 200) + "..."), e.getMessage());
        assertTrue(!e.getMessage().contains(longo.substring(0, 201)));
        assertEquals("{\"a\":1}", EventoInvalidoException.inicio("{\"a\":1}"));
    }

    @Test
    void mensagem_da_causa_tambem_e_truncada_e_fica_em_uma_linha() {
        String causa = ValidadorEnvelope.causaRaiz(new RuntimeException(new IllegalStateException("a\n  b " + "z".repeat(500))));
        assertEquals("IllegalStateException: a b " + "z".repeat(ValidadorEnvelope.LIMITE_CAUSA - 4) + "...", causa);
        assertEquals("RuntimeException: null", ValidadorEnvelope.causaRaiz(new RuntimeException()));
    }

    @Test
    void payload_e_data_sao_preservados() {
        CrudOperation e = ValidadorEnvelope.converter(VALIDO);
        assertEquals(7L, e.payload().pgId());
        assertEquals(Map.of("name", "Ana Souza", "document", "123.456.789-00", "createdAt", "2026-11-01T10:00:00Z"),
                e.payload().data());
    }
}
