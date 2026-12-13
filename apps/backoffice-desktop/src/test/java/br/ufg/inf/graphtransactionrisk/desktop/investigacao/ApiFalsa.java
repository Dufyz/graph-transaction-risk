package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

final class ApiFalsa implements AutoCloseable {

    record Resposta(int status, String corpo) {
    }

    private final HttpServer servidor;
    private final Map<String, Resposta> respostas = new ConcurrentHashMap<>();
    final List<String> requisicoes = new CopyOnWriteArrayList<>();

    ApiFalsa() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", troca -> {
            String caminho = troca.getRequestURI().getRawPath()
                    + (troca.getRequestURI().getRawQuery() == null ? "" : "?" + troca.getRequestURI().getRawQuery());
            requisicoes.add(caminho);
            Resposta resposta = respostas.getOrDefault(caminho, new Resposta(404, "{}"));
            byte[] corpo = resposta.corpo().getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(resposta.status(), corpo.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        });
        servidor.start();
    }

    ApiFalsa responder(String caminho, int status, String corpo) {
        respostas.put(caminho, new Resposta(status, corpo));
        return this;
    }

    String url() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort();
    }

    @Override
    public void close() {
        servidor.stop(0);
    }
}
