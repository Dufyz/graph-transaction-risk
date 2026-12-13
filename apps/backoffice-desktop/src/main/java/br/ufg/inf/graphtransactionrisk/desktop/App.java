package br.ufg.inf.graphtransactionrisk.desktop;

import br.ufg.inf.graphtransactionrisk.desktop.controlador.PrincipalControlador;
import br.ufg.inf.graphtransactionrisk.desktop.infra.ConfiguracaoApi;
import br.ufg.inf.graphtransactionrisk.desktop.infra.ConfiguracaoBanco;
import br.ufg.inf.graphtransactionrisk.desktop.infra.FabricaPersistencia;
import br.ufg.inf.graphtransactionrisk.desktop.infra.ConfiguracaoRedis;
import br.ufg.inf.graphtransactionrisk.desktop.infra.PublicadorEventosRedis;
import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ClienteInvestigacao;
import jakarta.persistence.EntityManagerFactory;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.stage.Stage;

/**
 * Aplicação JavaFX do backoffice de risco de transações.
 *
 * <p>Ao iniciar, carrega a configuração do banco ({@link br.ufg.inf.graphtransactionrisk.desktop.infra.ConfiguracaoBanco}),
 * do Redis e da API, abre a janela principal ({@code principal.fxml}) e entrega aos controladores o
 * {@code EntityManagerFactory}, o publicador de eventos e o cliente da API de investigação.
 */
public class App extends Application {

    private EntityManagerFactory fabrica;
    private PublicadorEventosRedis publicador;

    /**
     * Abre a janela principal com as abas de cadastro, a fila de revisão e a investigação.
     *
     * @param palco janela principal fornecida pelo JavaFX
     * @throws Exception se o banco não puder ser aberto ou o FXML não puder ser carregado
     */
    @Override
    public void start(Stage palco) throws Exception {
        fabrica = FabricaPersistencia.criar(ConfiguracaoBanco.carregar());
        publicador = new PublicadorEventosRedis(ConfiguracaoRedis.carregar().uri());
        FXMLLoader loader = new FXMLLoader(App.class.getResource("/fxml/principal.fxml"));
        Scene cena = new Scene(loader.load(), 980, 620);
        PrincipalControlador principal = loader.getController();
        principal.inicializar(fabrica, publicador,
                new ClienteInvestigacao(ConfiguracaoApi.carregar().urlBase()));
        palco.setTitle("Backoffice - Risco de Transações");
        palco.setScene(cena);
        palco.show();
    }

    /**
     * Fecha o publicador do Redis e a fábrica de persistência.
     */
    @Override
    public void stop() {
        if (publicador != null) {
            publicador.close();
        }
        if (fabrica != null) {
            fabrica.close();
        }
    }

    /**
     * Ponto de entrada da aplicação.
     *
     * @param args argumentos de linha de comando, repassados ao JavaFX
     */
    public static void main(String[] args) {
        launch(args);
    }
}
