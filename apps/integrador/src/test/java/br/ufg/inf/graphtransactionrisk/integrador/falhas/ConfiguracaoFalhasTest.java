package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Configuração, política de retry, envelope e registros da dead-letter: sem Camel rodando. */
class ConfiguracaoFalhasTest {

    @Test
    void padroes_somam_cerca_de_um_segundo_e_meio_de_espera() {
        ConfiguracaoFalhas p = ConfiguracaoFalhas.PADRAO;
        assertEquals(3, p.retryMax());
        assertEquals(200, p.atrasoInicialMs());
        assertEquals(2.0, p.multiplicador());
        assertEquals(2_000, p.atrasoMaximoMs());
        assertEquals(30, p.intervaloReprocessoS());
        assertEquals(10, p.limiteReprocesso());
        assertEquals(1_400, p.esperaTotalMs());
    }

    @Test
    void espera_total_respeita_o_teto_de_cada_atraso() {
        assertEquals(200 + 400 + 500 + 500, new ConfiguracaoFalhas(4, 200, 2.0, 500, 30, 10).esperaTotalMs());
        assertEquals(0, new ConfiguracaoFalhas(0, 200, 2.0, 500, 30, 10).esperaTotalMs());
    }

    @Test
    void ambiente_vazio_usa_os_padroes() {
        assertEquals(ConfiguracaoFalhas.PADRAO, ConfiguracaoFalhas.deAmbiente(nome -> null));
        assertEquals(ConfiguracaoFalhas.PADRAO, ConfiguracaoFalhas.deAmbiente(nome -> "  "));
    }

    @Test
    void ambiente_sobrescreve_cada_parametro() {
        Map<String, String> env = Map.of(
                ConfiguracaoFalhas.VAR_RETRY_MAX, "5",
                ConfiguracaoFalhas.VAR_RETRY_ATRASO_MS, " 100 ",
                ConfiguracaoFalhas.VAR_RETRY_MULTIPLICADOR, "1.5",
                ConfiguracaoFalhas.VAR_RETRY_ATRASO_MAX_MS, "1000",
                ConfiguracaoFalhas.VAR_REPROCESSO_INTERVALO_S, "60",
                ConfiguracaoFalhas.VAR_REPROCESSO_LIMITE, "3");

        assertEquals(new ConfiguracaoFalhas(5, 100, 1.5, 1000, 60, 3), ConfiguracaoFalhas.deAmbiente(env::get));
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource({
            "INTEGRADOR_RETRY_MAX, abc",
            "INTEGRADOR_RETRY_MAX, -1",
            "INTEGRADOR_RETRY_MAX, 21",
            "INTEGRADOR_RETRY_MAX, 99999999999",
            "INTEGRADOR_RETRY_ATRASO_MS, -5",
            "INTEGRADOR_RETRY_ATRASO_MS, 5000",
            "INTEGRADOR_RETRY_MULTIPLICADOR, 0.5",
            "INTEGRADOR_RETRY_MULTIPLICADOR, x",
            "INTEGRADOR_RETRY_MULTIPLICADOR, NaN",
            "INTEGRADOR_RETRY_ATRASO_MAX_MS, 10",
            "INTEGRADOR_REPROCESSO_INTERVALO_S, 0",
            "INTEGRADOR_REPROCESSO_LIMITE, 0"})
    void valor_invalido_falha_na_partida_com_o_nome_da_variavel(String nome, String valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> ConfiguracaoFalhas.deAmbiente(n -> n.equals(nome) ? valor : null));
        assertTrue(erro.getMessage().contains(nome), erro.getMessage());
    }

    @Test
    void ambiente_obrigatorio() {
        assertThrows(NullPointerException.class, () -> ConfiguracaoFalhas.deAmbiente(null));
    }

    @Test
    void politica_tenta_ate_o_maximo_e_nunca_no_reenvio_do_reprocessador() {
        PoliticaRetry politica = new PoliticaRetry(2);
        Exchange troca = new DefaultExchange(new DefaultCamelContext());

        assertTrue(politica.matches(troca), "sem contador: primeira retentativa");
        troca.getMessage().setHeader(Exchange.REDELIVERY_COUNTER, 2);
        assertTrue(politica.matches(troca));
        troca.getMessage().setHeader(Exchange.REDELIVERY_COUNTER, 3);
        assertFalse(politica.matches(troca));

        troca.getMessage().setHeader(Exchange.REDELIVERY_COUNTER, 1);
        troca.getMessage().setHeader(EncaminhadorDlq.HEADER_DLQ_ID, 7L);
        assertFalse(politica.matches(troca));

        assertFalse(new PoliticaRetry(0).matches(new DefaultExchange(new DefaultCamelContext())));
        assertThrows(IllegalArgumentException.class, () -> new PoliticaRetry(-1));
        assertTrue(politica.toString().contains("2"));
    }

    @Test
    void envelope_serializa_todos_os_campos_e_nulos_explicitos() {
        UUID eventId = UUID.randomUUID();
        Instant quando = Instant.parse("2026-12-01T10:00:00Z");
        String evento = "{\"a\":\"<b>\"}";

        JsonObject json = JsonParser.parseString(new EnvelopeDlq(9L, "spd.pg.events", eventId, "customer.created",
                "Customer", StatusDeadLetter.PENDENTE, "erro", 4, quando, evento).paraJson()).getAsJsonObject();

        assertEquals(9L, json.get("dlqId").getAsLong());
        assertEquals(eventId.toString(), json.get("eventId").getAsString());
        assertEquals("2026-12-01T10:00:00Z", json.get("falhouEm").getAsString());
        assertEquals(evento, json.get("evento").getAsString());
        assertEquals(10, json.size());

        JsonObject semDados = JsonParser.parseString(new EnvelopeDlq(null, null, null, null, null,
                StatusDeadLetter.INVALIDO, null, 1, quando, null).paraJson()).getAsJsonObject();
        assertTrue(semDados.get("dlqId").isJsonNull());
        assertTrue(semDados.get("eventId").isJsonNull());
        assertTrue(semDados.get("evento").isJsonNull());
        assertThrows(NullPointerException.class, () -> new EnvelopeDlq(null, null, null, null, null, null, null, 1,
                quando, null));
    }

    @Test
    void dead_letter_nova_so_aceita_pendente_ou_invalido() {
        assertThrows(IllegalArgumentException.class, () -> new DeadLetter.Nova("c", null, null, null,
                StatusDeadLetter.REPROCESSADO, "e", 1, "{}"));
        assertThrows(IllegalArgumentException.class, () -> new DeadLetter.Nova("c", null, null, null,
                StatusDeadLetter.ABANDONADO, "e", 1, "{}"));
        assertThrows(NullPointerException.class, () -> new DeadLetter.Nova(null, null, null, null,
                StatusDeadLetter.PENDENTE, "e", 1, "{}"));
        assertThrows(NullPointerException.class, () -> new DeadLetter(1, "c", null, null, null, null, "e", 1, 0,
                null, null, "{}"));
    }

    @Test
    void descricao_do_erro_e_classificacao() {
        assertEquals("erro desconhecido", EncaminhadorDlq.descrever(null));
        assertTrue(EncaminhadorDlq.descrever(new IllegalStateException("x".repeat(5000))).endsWith("..."));
        assertFalse(EncaminhadorDlq.invalido(null));
        assertFalse(EncaminhadorDlq.invalido(new IllegalStateException("Neo4j")));
        assertTrue(EncaminhadorDlq.invalido(new RuntimeException(
                new br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException("campo"))));
        assertNull(EncaminhadorDlq.identificar(new DefaultExchange(new DefaultCamelContext()).getMessage(), "")
                .eventId());
    }

    @Test
    void encaminhador_exige_dependencias() {
        FalhasParaTeste f = new FalhasParaTeste();
        assertThrows(NullPointerException.class, () -> new EncaminhadorDlq(null, f.publicador()));
        assertThrows(NullPointerException.class, () -> new EncaminhadorDlq(f.repositorio, null));
    }
}
