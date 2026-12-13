package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ClienteInvestigacao;
import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ContaDoDispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.investigacao.DispositivoCompartilhado;
import br.ufg.inf.graphtransactionrisk.desktop.investigacao.LayoutRede;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.geometry.VPos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;

/**
 * Tela de investigação da rede: busca na API os dispositivos compartilhados por várias contas e desenha o anel do dispositivo selecionado.
 *
 * <p>No centro fica o dispositivo analisado; em volta, as contas que o usam (número e titular) e, se houver, outros dispositivos ligados às mesmas contas. As consultas rodam fora da thread da interface.
 */
public class InvestigacaoControlador {

    private static final Color COR_ANALISADO = Color.web("#C0392B");
    private static final Color COR_CONTA = Color.web("#2E86C1");
    private static final Color COR_OUTRO = Color.web("#E67E22");
    private static final Color COR_ARESTA = Color.web("#7F8C8D");
    private static final Color COR_FUNDO_ROTULO = Color.rgb(255, 255, 255, 0.9);

    @FXML private Spinner<Integer> minContasCampo;
    @FXML private ListView<DispositivoCompartilhado> dispositivosLista;
    @FXML private Label situacaoRotulo;
    @FXML private Pane rede;

    private ClienteInvestigacao cliente;
    private List<DispositivoCompartilhado> dispositivos = List.of();
    private LayoutRede.Rede redeAtual;

    /**
     * Liga a tela ao cliente da API.
     *
     * @param cliente cliente da API de investigação
     */
    public void inicializar(ClienteInvestigacao cliente) {
        this.cliente = cliente;
    }

    @FXML
    void initialize() {
        minContasCampo.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(2, 50, 2));
        dispositivosLista.setCellFactory(lista -> new ListCell<>() {
            @Override
            protected void updateItem(DispositivoCompartilhado item, boolean vazio) {
                super.updateItem(item, vazio);
                setText(vazio || item == null ? null : item.identificador() + "  (" + item.qtdContas() + " contas)");
            }
        });
        dispositivosLista.getSelectionModel().selectedItemProperty()
                .addListener((obs, antigo, novo) -> carregarRede(novo));
        rede.widthProperty().addListener((obs, a, b) -> desenhar());
        rede.heightProperty().addListener((obs, a, b) -> desenhar());
    }

    /**
     * Busca os dispositivos compartilhados com pelo menos o mínimo de contas escolhido, preenche a lista e seleciona o primeiro. Se a API falhar, mostra o motivo na linha de situação.
     */
    @FXML
    public void buscar() {
        if (cliente == null) {
            return;
        }
        int minContas = minContasCampo.getValue();
        situacaoRotulo.setText("Consultando " + cliente.urlBase() + "...");
        emSegundoPlano(() -> cliente.dispositivosCompartilhados(minContas), lista -> {
            dispositivos = lista;
            dispositivosLista.setItems(FXCollections.observableArrayList(lista));
            redeAtual = null;
            desenhar();
            if (lista.isEmpty()) {
                situacaoRotulo.setText("Nenhum dispositivo usado por " + minContas + " ou mais contas.");
            } else {
                situacaoRotulo.setText(lista.size() + " dispositivo(s) compartilhado(s). Selecione um para ver a rede.");
                dispositivosLista.getSelectionModel().selectFirst();
            }
        });
    }

    private void carregarRede(DispositivoCompartilhado dispositivo) {
        if (dispositivo == null) {
            return;
        }
        situacaoRotulo.setText("Carregando as contas de " + dispositivo.identificador() + "...");
        String chave = dispositivo.id() != null ? dispositivo.id() : dispositivo.fingerprint();
        List<DispositivoCompartilhado> todos = dispositivos;
        emSegundoPlano(() -> cliente.contasDoDispositivo(chave), contas -> {
            if (dispositivo != dispositivosLista.getSelectionModel().getSelectedItem()) {
                return;
            }
            redeAtual = LayoutRede.montar(dispositivo, contas, todos);
            desenhar();
            situacaoRotulo.setText(descrever(dispositivo, contas, redeAtual));
        });
    }

    static String descrever(DispositivoCompartilhado dispositivo, List<ContaDoDispositivo> contas,
                            LayoutRede.Rede rede) {
        long outros = rede.contar(LayoutRede.Tipo.OUTRO_DISPOSITIVO);
        String texto = dispositivo.identificador() + " é usado por " + contas.size() + " contas";
        return outros == 0 ? texto + "." : texto + "; " + outros + " outro(s) dispositivo(s) compartilhado(s) ligam essas contas.";
    }

    private <T> void emSegundoPlano(Supplier<T> consulta, Consumer<T> aoConcluir) {
        CompletableFuture.supplyAsync(consulta).whenComplete((resultado, erro) -> Platform.runLater(() -> {
            if (erro != null) {
                Throwable causa = erro.getCause() != null ? erro.getCause() : erro;
                situacaoRotulo.setText(causa.getMessage());
            } else {
                aoConcluir.accept(resultado);
            }
        }));
    }

    void desenhar() {
        rede.getChildren().clear();
        if (redeAtual == null) {
            return;
        }
        double largura = rede.getWidth();
        double altura = rede.getHeight();
        double raio = Math.max(Math.min(largura, altura) / 2 - 60, 40);
        double cx = largura / 2;
        double cy = altura / 2;
        Map<String, double[]> posicoes = new HashMap<>();
        for (LayoutRede.No no : redeAtual.nos()) {
            posicoes.put(no.chave(), new double[] {cx + no.x() * raio, cy + no.y() * raio});
        }
        for (LayoutRede.Aresta aresta : redeAtual.arestas()) {
            double[] a = posicoes.get(aresta.de());
            double[] b = posicoes.get(aresta.para());
            Line linha = new Line(a[0], a[1], b[0], b[1]);
            linha.setStroke(COR_ARESTA);
            linha.setStrokeWidth(1.5);
            rede.getChildren().add(linha);
        }
        for (LayoutRede.No no : redeAtual.nos()) {
            double[] p = posicoes.get(no.chave());
            Circle circulo = new Circle(p[0], p[1], no.tipo() == LayoutRede.Tipo.CONTA ? 14 : 20, cor(no.tipo()));
            circulo.setStroke(Color.WHITE);
            circulo.setStrokeWidth(2);
            Text rotulo = new Text(no.rotulo() + (no.detalhe().isEmpty() ? "" : "\n" + no.detalhe()));
            rotulo.setFont(Font.font(null, no.tipo() == LayoutRede.Tipo.CONTA ? FontWeight.NORMAL : FontWeight.BOLD, 11));
            rotulo.setTextAlignment(TextAlignment.CENTER);
            rotulo.setTextOrigin(VPos.TOP);
            rotulo.setX(p[0] - rotulo.getLayoutBounds().getWidth() / 2);
            rotulo.setY(p[1] + circulo.getRadius() + 4);
            Rectangle fundo = new Rectangle(rotulo.getX() - 3, rotulo.getY() - 1,
                    rotulo.getLayoutBounds().getWidth() + 6, rotulo.getLayoutBounds().getHeight() + 2);
            fundo.setFill(COR_FUNDO_ROTULO);
            fundo.setArcWidth(6);
            fundo.setArcHeight(6);
            rede.getChildren().addAll(circulo, fundo, rotulo);
        }
    }

    private static Color cor(LayoutRede.Tipo tipo) {
        return switch (tipo) {
            case DISPOSITIVO_ANALISADO -> COR_ANALISADO;
            case CONTA -> COR_CONTA;
            case OUTRO_DISPOSITIVO -> COR_OUTRO;
        };
    }
}
