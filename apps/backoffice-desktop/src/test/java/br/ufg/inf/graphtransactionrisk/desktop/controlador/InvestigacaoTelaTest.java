package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ClienteInvestigacao;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.text.Text;
import org.junit.jupiter.api.Test;

class InvestigacaoTelaTest {

    private static HttpServer api() throws Exception {
        HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/", troca -> {
            String caminho = troca.getRequestURI().getPath();
            String corpo = caminho.endsWith("/accounts")
                    ? "[{\"conta\":\"a1\",\"numero\":\"DEMO-0001\",\"titular\":\"Ana\"},"
                      + "{\"conta\":\"a2\",\"numero\":\"DEMO-0002\",\"titular\":\"Bruno\"},"
                      + "{\"conta\":\"a3\",\"numero\":\"DEMO-0003\",\"titular\":\"Carla\"},"
                      + "{\"conta\":\"a4\",\"numero\":\"DEMO-0004\",\"titular\":\"Davi\"}]"
                    : "[{\"id\":\"d-1\",\"fingerprint\":\"demo-dev-compartilhado-01\",\"qtdContas\":4,"
                      + "\"contas\":[\"a1\",\"a2\",\"a3\",\"a4\"]}]";
            byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
            troca.sendResponseHeaders(200, bytes.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(bytes);
            }
        });
        servidor.start();
        return servidor;
    }

    @Test
    void desenhaOAnelDoDispositivoCompartilhado() throws Exception {
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException jaIniciado) {
        } catch (UnsupportedOperationException semTela) {
            assumeTrue(false, "Ambiente sem interface gráfica: " + semTela.getMessage());
        }
        HttpServer servidor = api();
        try {
            CompletableFuture<Pane> pronto = new CompletableFuture<>();
            CompletableFuture<Label> situacao = new CompletableFuture<>();
            Platform.runLater(() -> {
                try {
                    FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/investigacao.fxml"));
                    BorderPane tela = loader.load();
                    new Scene(tela, 900, 600);
                    tela.applyCss();
                    tela.layout();
                    InvestigacaoControlador controlador = loader.getController();
                    controlador.inicializar(new ClienteInvestigacao(
                            "http://127.0.0.1:" + servidor.getAddress().getPort()));
                    Pane rede = (Pane) tela.getCenter();
                    situacao.complete((Label) tela.getBottom());
                    rede.getChildren().addListener((javafx.collections.ListChangeListener<javafx.scene.Node>) mudanca -> {
                        if (rede.getChildren().stream().filter(Circle.class::isInstance).count() >= 5) {
                            pronto.complete(rede);
                        }
                    });
                    controlador.buscar();
                } catch (Throwable e) {
                    pronto.completeExceptionally(e);
                }
            });
            Pane rede = pronto.get(20, TimeUnit.SECONDS);
            CompletableFuture<List<String>> textos = new CompletableFuture<>();
            Platform.runLater(() -> textos.complete(rede.getChildren().stream()
                    .filter(Text.class::isInstance).map(n -> ((Text) n).getText()).toList()));

            assertEquals(5, rede.getChildren().stream().filter(Circle.class::isInstance).count());
            assertEquals(4, rede.getChildren().stream().filter(Line.class::isInstance).count());
            List<String> rotulos = textos.get(5, TimeUnit.SECONDS);
            assertTrue(rotulos.contains("demo-dev-compartilhado-01\n4 contas"));
            assertTrue(rotulos.contains("DEMO-0003\nCarla"));
            assertTrue(situacao.get().getText().isEmpty() || situacao.get().getText().contains("4 contas")
                    || situacao.get().getText().contains("Carregando"));
        } finally {
            servidor.stop(0);
        }
    }
}
