package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * Cliente HTTP dos endpoints {@code /investigation} da risk-api.
 *
 * <p>Falhas de rede, respostas fora de 2xx e JSON inválido viram {@link FalhaApiException} com mensagem que pode ser mostrada ao usuário.
 */
public class ClienteInvestigacao {

    private static final Type LISTA_DISPOSITIVOS = new TypeToken<List<DispositivoCompartilhado>>() { }.getType();
    private static final Type LISTA_CONTAS = new TypeToken<List<ContaDoDispositivo>>() { }.getType();

    private final String urlBase;
    private final HttpClient http;
    private final Gson gson = new Gson();

    /**
     * Cria o cliente.
     *
     * @param urlBase endereço da API, sem barra final
     */
    public ClienteInvestigacao(String urlBase) {
        this.urlBase = urlBase;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /**
     * Endereço da API usado nas consultas.
     *
     * @return endereço da API usado nas consultas
     */
    public String urlBase() {
        return urlBase;
    }

    /**
     * Lista os dispositivos usados por pelo menos {@code minContas} contas ({@code GET /investigation/shared-devices}).
     *
     * @param minContas mínimo de contas por dispositivo
     * @return dispositivos encontrados; lista vazia se não houver nenhum
     * @throws FalhaApiException se a API não responder ou responder com erro
     */
    public List<DispositivoCompartilhado> dispositivosCompartilhados(int minContas) {
        List<DispositivoCompartilhado> lista =
                get("/investigation/shared-devices?minAccounts=" + minContas, LISTA_DISPOSITIVOS, false);
        return lista == null ? List.of() : lista;
    }

    /**
     * Lista as contas que usam o dispositivo ({@code GET /investigation/shared-devices/{id}/accounts}).
     *
     * @param dispositivo identificador do dispositivo na API
     * @return contas com número e titular; lista vazia se a API responder 404
     * @throws FalhaApiException se a API não responder ou responder com erro
     */
    public List<ContaDoDispositivo> contasDoDispositivo(String dispositivo) {
        String caminho = "/investigation/shared-devices/"
                + URLEncoder.encode(dispositivo, StandardCharsets.UTF_8).replace("+", "%20") + "/accounts";
        List<ContaDoDispositivo> lista = get(caminho, LISTA_CONTAS, true);
        return lista == null ? List.of() : lista;
    }

    private <T> T get(String caminho, Type tipo, boolean naoEncontradoVazio) {
        HttpRequest requisicao = HttpRequest.newBuilder(URI.create(urlBase + caminho))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> resposta;
        try {
            resposta = http.send(requisicao, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (ConnectException e) {
            throw new FalhaApiException("Não foi possível conectar à API em " + urlBase
                    + ". Verifique se a risk-api está rodando.", e);
        } catch (IOException e) {
            throw new FalhaApiException("Falha de comunicação com a API em " + urlBase + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FalhaApiException("Consulta à API interrompida", e);
        }
        if (resposta.statusCode() == 404 && naoEncontradoVazio) {
            return null;
        }
        if (resposta.statusCode() / 100 != 2) {
            throw new FalhaApiException("A API respondeu " + resposta.statusCode() + " para " + caminho);
        }
        try {
            return gson.fromJson(resposta.body(), tipo);
        } catch (JsonParseException e) {
            throw new FalhaApiException("Resposta inválida da API para " + caminho, e);
        }
    }
}
