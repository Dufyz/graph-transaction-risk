package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.DecisaoRisco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.RegraRisco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RevisaoServico;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

/**
 * Fila de revisão do analista: lista as transações com decisão {@code REVISAR} e permite aprová-las ou bloqueá-las.
 *
 * <p>A decisão é gravada no PostgreSQL e publicada como {@code transaction.reviewed}, que o integrador leva ao Neo4j.
 */
public class RevisaoControlador {

    @FXML private TableView<DecisaoRisco> tabela;
    @FXML private Label detalheRotulo;
    @FXML private Button aprovarBotao;
    @FXML private Button bloquearBotao;
    @FXML private Label situacaoRotulo;

    private RevisaoServico servico;

    @FXML
    void initialize() {
        tabela.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        coluna("Avaliada em", d -> Formatos.dataHora(d.getEvaluatedAt()));
        coluna("Data", d -> Formatos.dataHora(d.getTransacao().getTimestamp()));
        coluna("Origem", d -> d.getTransacao().getOrigem().getNumber());
        coluna("Destino", d -> d.getTransacao().getDestino().getNumber());
        coluna("Valor", d -> d.getTransacao().getAmount().toPlainString() + " " + d.getTransacao().getCurrency());
        coluna("Score", d -> String.valueOf(d.getScore()));
        coluna("Regras", RevisaoControlador::regras);
        aprovarBotao.disableProperty().bind(tabela.getSelectionModel().selectedItemProperty().isNull());
        bloquearBotao.disableProperty().bind(tabela.getSelectionModel().selectedItemProperty().isNull());
        tabela.getSelectionModel().selectedItemProperty()
                .addListener((obs, antiga, nova) -> detalheRotulo.setText(descrever(nova)));
        detalheRotulo.setText(descrever(null));
    }

    /**
     * Liga a tela ao serviço.
     *
     * @param servico serviço que lista a fila e grava a decisão
     */
    public void inicializar(RevisaoServico servico) {
        this.servico = servico;
    }

    /**
     * Consulta a fila de novo e mostra quantas transações aguardam revisão. Se a consulta falhar, esvazia a tabela e mostra o motivo.
     */
    @FXML
    public void recarregar() {
        try {
            List<DecisaoRisco> pendentes = servico.listarPendentes();
            tabela.setItems(FXCollections.observableArrayList(pendentes));
            situacaoRotulo.setText(pendentes.isEmpty()
                    ? "Nenhuma transação aguardando revisão."
                    : pendentes.size() + " transação(ões) aguardando revisão.");
        } catch (RuntimeException e) {
            tabela.setItems(FXCollections.observableArrayList());
            situacaoRotulo.setText("Não foi possível carregar a fila: " + e.getMessage());
        }
    }

    /**
     * Aprova a transação selecionada. Não faz nada se não houver seleção.
     */
    @FXML
    public void aprovar() {
        decidir(Decisao.APROVAR);
    }

    /**
     * Bloqueia a transação selecionada. Não faz nada se não houver seleção.
     */
    @FXML
    public void bloquear() {
        decidir(Decisao.BLOQUEAR);
    }

    private void decidir(Decisao decisao) {
        DecisaoRisco selecionada = tabela.getSelectionModel().getSelectedItem();
        if (selecionada == null) {
            return;
        }
        Long id = selecionada.getId();
        String mensagem;
        try {
            servico.decidir(id, decisao);
            mensagem = "Transação #" + id + (decisao == Decisao.APROVAR ? " aprovada." : " bloqueada.");
        } catch (RuntimeException e) {
            mensagem = e.getMessage();
        }
        recarregar();
        situacaoRotulo.setText(mensagem);
    }

    static String descrever(DecisaoRisco decisao) {
        if (decisao == null) {
            return "Selecione uma transação para aprovar ou bloquear.";
        }
        Transacao t = decisao.getTransacao();
        return "Transação #" + decisao.getId()
                + "\nDe " + t.getOrigem().getNumber() + " para " + t.getDestino().getNumber()
                + "\nValor: " + t.getAmount().toPlainString() + " " + t.getCurrency()
                + "\nCanal: " + t.getChannel()
                + "\nScore: " + decisao.getScore()
                + "\nRegras: " + (decisao.getRegras().isEmpty() ? "nenhuma" : regras(decisao));
    }

    private static String regras(DecisaoRisco decisao) {
        return decisao.getRegras().stream().map(RegraRisco::getCode).sorted().collect(Collectors.joining(", "));
    }

    private void coluna(String titulo, Function<DecisaoRisco, String> valor) {
        TableColumn<DecisaoRisco, String> coluna = new TableColumn<>(titulo);
        coluna.setCellValueFactory(dados -> new SimpleStringProperty(valor.apply(dados.getValue())));
        tabela.getColumns().add(coluna);
    }
}
