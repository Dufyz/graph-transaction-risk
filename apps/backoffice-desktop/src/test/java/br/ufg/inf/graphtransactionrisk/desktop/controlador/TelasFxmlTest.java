package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ClienteInvestigacao;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import org.junit.jupiter.api.Test;

class TelasFxmlTest {

    @Test
    void carregaTodasAsAbasELigaOsControladores() throws Exception {
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException jaIniciado) {
        } catch (UnsupportedOperationException semTela) {
            assumeTrue(false, "Ambiente sem interface gráfica: " + semTela.getMessage());
        }
        EntityManagerFactory fabrica = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:telas;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
        CompletableFuture<List<Integer>> colunas = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/principal.fxml"));
                TabPane abas = loader.load();
                PrincipalControlador principal = loader.getController();
                principal.inicializar(fabrica, evento -> { }, new ClienteInvestigacao("http://127.0.0.1:9"));
                colunas.complete(abas.getTabs().stream()
                        .map(aba -> ((javafx.scene.layout.BorderPane) aba.getContent()).getCenter())
                        .map(centro -> centro instanceof TableView<?> tabela ? tabela.getColumns().size() : 0)
                        .toList());
            } catch (Throwable e) {
                colunas.completeExceptionally(e);
            }
        });
        List<Integer> resultado = colunas.get(30, TimeUnit.SECONDS);
        assertNotNull(resultado);
        assertEquals(List.of(4, 4, 3, 5, 7, 0), resultado);
        fabrica.close();
    }
}
