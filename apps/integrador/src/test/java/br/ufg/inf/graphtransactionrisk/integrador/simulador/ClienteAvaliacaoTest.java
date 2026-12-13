package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ClienteAvaliacaoTest {

    private static final TransacaoSimulada TRANSACAO = new TransacaoSimulada(
            UUID.fromString("00000000-0000-4000-8000-000000000001"), TipoTransacao.VALOR_ALTO,
            UUID.fromString("00000000-0000-4000-8000-000000000002"),
            UUID.fromString("00000000-0000-4000-8000-000000000003"),
            UUID.fromString("00000000-0000-4000-8000-000000000004"),
            new BigDecimal("5200.00"), "app", Instant.parse("2026-12-06T12:00:00Z"));

    private HttpServer servidor;

    @AfterEach
    void parar() {
        if (servidor != null) {
            servidor.stop(0);
        }
    }

    /** API falsa em uma porta livre, respondendo sempre com o status, o corpo e o Server-Timing dados. */
    private String apiFalsa(int status, String corpo, String serverTiming, AtomicReference<String> recebido)
            throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/transactions/evaluate", troca -> {
            recebido.set(new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (serverTiming != null) {
                troca.getResponseHeaders().add("Server-Timing", serverTiming);
            }
            byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
            troca.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = troca.getResponseBody()) {
                out.write(bytes);
            }
        });
        servidor.start();
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/";
    }

    @Test
    void envia_o_corpo_da_avaliacao_e_le_resposta_e_server_timing() throws Exception {
        AtomicReference<String> recebido = new AtomicReference<>();
        String url = apiFalsa(200, """
                {"transacaoId":"x","score":75,"decisao":"BLOQUEAR","regras":["VALOR_ALTO","CICLO"],"completa":true}""",
                "motor;dur=12.500, gravacao;dur=3.250", recebido);

        Amostra amostra;
        try (ClienteAvaliacao cliente = new ClienteAvaliacao(url)) {
            amostra = cliente.avaliar(TRANSACAO, System.nanoTime());
        }

        JsonObject json = new Gson().fromJson(recebido.get(), JsonObject.class);
        assertEquals(TRANSACAO.id().toString(), json.get("id").getAsString());
        assertEquals(TRANSACAO.origemId().toString(), json.get("contaOrigemId").getAsString());
        assertEquals(TRANSACAO.destinoId().toString(), json.get("contaDestinoId").getAsString());
        assertEquals(TRANSACAO.dispositivoId().toString(), json.get("dispositivoId").getAsString());
        assertEquals(new BigDecimal("5200.00"), json.get("valor").getAsBigDecimal());
        assertEquals("2026-12-06T12:00:00Z", json.get("momento").getAsString());
        assertEquals("BRL", json.get("moeda").getAsString());
        assertEquals("app", json.get("canal").getAsString());

        assertTrue(amostra.sucesso());
        assertEquals(TipoTransacao.VALOR_ALTO, amostra.tipo());
        assertEquals("BLOQUEAR", amostra.decisao());
        assertEquals(List.of("VALOR_ALTO", "CICLO"), amostra.regras());
        assertTrue(amostra.completa());
        assertEquals(12.5, amostra.motorMs());
        assertEquals(3.25, amostra.gravacaoMs());
        assertTrue(amostra.latenciaNanos() >= amostra.servicoNanos() && amostra.servicoNanos() > 0);
    }

    @Test
    void status_diferente_de_200_vira_erro() throws Exception {
        String url = apiFalsa(400, "{}", null, new AtomicReference<>());

        try (ClienteAvaliacao cliente = new ClienteAvaliacao(url)) {
            Amostra amostra = cliente.avaliar(TRANSACAO, System.nanoTime());

            assertFalse(amostra.sucesso());
            assertEquals(400, amostra.status());
            assertEquals("HTTP 400", amostra.erro());
        }
    }

    @Test
    void api_fora_do_ar_vira_erro_sem_excecao() {
        try (ClienteAvaliacao cliente = new ClienteAvaliacao("http://127.0.0.1:1")) {
            Amostra amostra = cliente.avaliar(TRANSACAO, System.nanoTime());

            assertFalse(amostra.sucesso());
            assertEquals(0, amostra.status());
            assertTrue(amostra.erro() != null && !amostra.erro().isBlank());
        }
    }

    @Test
    void resposta_sem_server_timing_deixa_tempos_do_servidor_vazios() {
        Amostra amostra = ClienteAvaliacao.ler(TipoTransacao.NORMAL, 10, 5, 200,
                "{\"decisao\":\"REVISAR\",\"regras\":[\"TEMPO_ESGOTADO\"],\"completa\":false}", null);

        assertTrue(amostra.sucesso());
        assertFalse(amostra.completa());
        assertTrue(Double.isNaN(amostra.motorMs()) && Double.isNaN(amostra.gravacaoMs()));
        assertNull(amostra.erro());
    }

    @Test
    void le_metricas_do_server_timing_em_qualquer_ordem() {
        assertEquals(4.0, ClienteAvaliacao.duracao("gravacao;dur=4, motor;dur=10.5", "gravacao").orElseThrow());
        assertEquals(10.5, ClienteAvaliacao.duracao("gravacao;dur=4, motor;dur=10.5", "motor").orElseThrow());
        assertEquals(7.0, ClienteAvaliacao.duracao("motor;desc=\"Motor\";dur=7", "motor").orElseThrow());
        assertTrue(ClienteAvaliacao.duracao("motorx;dur=1", "motor").isEmpty());
        assertTrue(ClienteAvaliacao.duracao(null, "motor").isEmpty());
    }
}
