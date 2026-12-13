package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente HTTP de {@code POST /transactions/evaluate} (java.net.http, sem dependências extras).
 * Mede o tempo de cada chamada e lê o cabeçalho {@code Server-Timing} da resposta.
 */
public final class ClienteAvaliacao implements ExecutorCarga.Avaliador, AutoCloseable {

    private static final Gson GSON = new Gson();
    private static final Duration TEMPO_MAXIMO = Duration.ofSeconds(10);

    private final HttpClient http;
    private final URI endpoint;

    /**
     * Cliente para {@code <urlBase>/transactions/evaluate}, com tempo limite de conexão de 5 s e de
     * resposta de 10 s.
     *
     * @param urlBase URL base da risk-api (ex.: {@code http://localhost:8080}); barra final é ignorada
     */
    public ClienteAvaliacao(String urlBase) {
        String base = urlBase.endsWith("/") ? urlBase.substring(0, urlBase.length() - 1) : urlBase;
        this.endpoint = URI.create(base + "/transactions/evaluate");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    /**
     * Endereço chamado.
     *
     * @return a URI de {@code POST /transactions/evaluate}
     */
    public URI endpoint() {
        return endpoint;
    }

    @Override
    public Amostra avaliar(TransacaoSimulada transacao, long agendadoNanos) {
        HttpRequest requisicao = HttpRequest.newBuilder(endpoint)
                .timeout(TEMPO_MAXIMO)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(corpo(transacao)))
                .build();
        long inicio = System.nanoTime();
        try {
            HttpResponse<String> resposta = http.send(requisicao, HttpResponse.BodyHandlers.ofString());
            long fim = System.nanoTime();
            return ler(transacao.tipo(), fim - agendadoNanos, fim - inicio, resposta.statusCode(),
                    resposta.body(), resposta.headers().firstValue("Server-Timing").orElse(null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long fim = System.nanoTime();
            return Amostra.falha(transacao.tipo(), fim - agendadoNanos, fim - inicio, 0, "interrompida");
        } catch (Exception e) {
            long fim = System.nanoTime();
            return Amostra.falha(transacao.tipo(), fim - agendadoNanos, fim - inicio, 0,
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** Corpo de {@code AvaliacaoRequisicao} (risk-api). */
    static String corpo(TransacaoSimulada t) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", t.id().toString());
        json.put("contaOrigemId", t.origemId().toString());
        json.put("contaDestinoId", t.destinoId().toString());
        json.put("valor", t.valor());
        json.put("moeda", "BRL");
        json.put("momento", t.momento().toString());
        json.put("canal", t.canal());
        json.put("dispositivoId", t.dispositivoId().toString());
        return GSON.toJson(json);
    }

    static Amostra ler(TipoTransacao tipo, long latenciaNanos, long servicoNanos, int status, String corpo,
                       String serverTiming) {
        if (status != 200) {
            return Amostra.falha(tipo, latenciaNanos, servicoNanos, status, "HTTP " + status);
        }
        JsonObject json = GSON.fromJson(corpo, JsonObject.class);
        List<String> regras = new ArrayList<>();
        JsonArray lista = json.has("regras") && json.get("regras").isJsonArray() ? json.getAsJsonArray("regras") : null;
        if (lista != null) {
            for (JsonElement regra : lista) {
                regras.add(regra.getAsString());
            }
        }
        return new Amostra(tipo, latenciaNanos, servicoNanos, status, json.get("completa").getAsBoolean(),
                json.get("decisao").getAsString(), List.copyOf(regras),
                duracao(serverTiming, "motor").orElse(Double.NaN),
                duracao(serverTiming, "gravacao").orElse(Double.NaN), null);
    }

    /** Valor de {@code dur} da métrica {@code nome} em um cabeçalho {@code Server-Timing}. */
    static OptionalDouble duracao(String serverTiming, String nome) {
        if (serverTiming == null) {
            return OptionalDouble.empty();
        }
        Matcher m = Pattern.compile("(?:^|,)\\s*" + Pattern.quote(nome) + "\\s*;[^,]*?dur=([0-9.]+)")
                .matcher(serverTiming);
        return m.find() ? OptionalDouble.of(Double.parseDouble(m.group(1))) : OptionalDouble.empty();
    }

    @Override
    public void close() {
        http.close();
    }
}
