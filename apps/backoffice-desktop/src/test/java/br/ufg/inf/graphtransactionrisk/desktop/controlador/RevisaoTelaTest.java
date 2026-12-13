package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.EventoCrud;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.MassaRevisao;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RevisaoServico;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import org.junit.jupiter.api.Test;

class RevisaoTelaTest {

    private record Estado(int antes, String detalhe, boolean botoesDesligadosSemSelecao, int depois,
                          String situacao) {
    }

    @Test
    void listaAFilaEBloqueiaATransacaoSelecionada() throws Exception {
        try {
            Platform.startup(() -> { });
        } catch (IllegalStateException jaIniciado) {
        } catch (UnsupportedOperationException semTela) {
            assumeTrue(false, "Ambiente sem interface gráfica: " + semTela.getMessage());
        }
        EntityManagerFactory fabrica = MassaRevisao.bancoEmMemoria("revisao-tela");
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Long primeira = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, t1, "CICLO");
        MassaRevisao.decisao(fabrica, "b", Decisao.REVISAR, 50, t1.plusSeconds(60));
        MassaRevisao.decisao(fabrica, "c", Decisao.APROVAR, 10, t1);
        List<EventoCrud> eventos = new ArrayList<>();
        CompletableFuture<Estado> estado = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/revisao.fxml"));
                BorderPane raiz = loader.load();
                RevisaoControlador controlador = loader.getController();
                controlador.inicializar(new RevisaoServico(fabrica, eventos::add));
                controlador.recarregar();
                TableView<?> tabela = (TableView<?>) raiz.getCenter();
                Button aprovar = (Button) raiz.lookup("#aprovarBotao");
                boolean desligados = aprovar.isDisabled();
                int antes = tabela.getItems().size();
                tabela.getSelectionModel().select(0);
                String detalhe = ((Label) raiz.lookup("#detalheRotulo")).getText();
                controlador.bloquear();
                estado.complete(new Estado(antes, detalhe, desligados, tabela.getItems().size(),
                        ((Label) raiz.lookup("#situacaoRotulo")).getText()));
            } catch (Throwable e) {
                estado.completeExceptionally(e);
            }
        });
        Estado e = estado.get(30, TimeUnit.SECONDS);

        assertEquals(2, e.antes());
        assertTrue(e.botoesDesligadosSemSelecao());
        assertTrue(e.detalhe().contains("Transação #" + primeira), e.detalhe());
        assertTrue(e.detalhe().contains("a-CICLO"), e.detalhe());
        assertEquals(1, e.depois());
        assertEquals("Transação #" + primeira + " bloqueada.", e.situacao());
        assertEquals(Decisao.BLOQUEAR, MassaRevisao.decisaoGravada(fabrica, primeira));
        assertEquals(1, eventos.size());
        fabrica.close();
    }
}
