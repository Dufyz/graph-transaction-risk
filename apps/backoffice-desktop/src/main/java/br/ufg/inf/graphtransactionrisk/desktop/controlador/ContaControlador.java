package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.StatusConta;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RepositorioGenerico;
import java.util.List;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TextField;

/**
 * Tela de contas: cadastro, edição e exclusão, sempre ligadas a um cliente.
 *
 * <p>Cada operação grava no PostgreSQL e publica o evento {@code account.*} correspondente.
 */
public class ContaControlador extends CrudControlador<Conta> {

    @FXML private ComboBox<Cliente> clienteCombo;
    @FXML private TextField numeroCampo;
    @FXML private ComboBox<StatusConta> statusCombo;

    private RepositorioGenerico<Conta, Long> contas;
    private RepositorioGenerico<Cliente, Long> clientes;

    /**
     * Liga a tela aos repositórios.
     *
     * @param contas repositório de contas, que publica os eventos
     * @param clientes repositório usado para listar os titulares
     */
    public void inicializar(RepositorioGenerico<Conta, Long> contas, RepositorioGenerico<Cliente, Long> clientes) {
        this.contas = contas;
        this.clientes = clientes;
    }

    @Override
    @FXML
    void initialize() {
        super.initialize();
        clienteCombo.setConverter(Formatos.conversor(c -> c.getName() + " (" + c.getDocument() + ")"));
        statusCombo.setItems(FXCollections.observableArrayList(StatusConta.values()));
        statusCombo.setValue(StatusConta.ATIVA);
    }

    @Override
    protected void configurarColunas() {
        coluna("Número", Conta::getNumber);
        coluna("Titular", c -> c.getCliente().getName());
        coluna("Status", c -> c.getStatus().name());
        coluna("Abertura", c -> Formatos.dataHora(c.getOpenedAt()));
    }

    private void coluna(String titulo, Function<Conta, String> valor) {
        TableColumn<Conta, String> coluna = new TableColumn<>(titulo);
        coluna.setCellValueFactory(dados -> new SimpleStringProperty(valor.apply(dados.getValue())));
        tabela.getColumns().add(coluna);
    }

    @Override
    protected void recarregarOpcoes() {
        Cliente escolhido = clienteCombo.getValue();
        List<Cliente> lista = clientes.consultar("select c from Cliente c order by c.name");
        clienteCombo.setItems(FXCollections.observableArrayList(lista));
        if (escolhido != null) {
            lista.stream().filter(c -> c.getId().equals(escolhido.getId())).findFirst()
                    .ifPresent(clienteCombo::setValue);
        }
    }

    @Override
    protected List<Conta> carregar() {
        return contas.consultar("select c from Conta c join fetch c.cliente order by c.number");
    }

    @Override
    protected void preencher(Conta conta) {
        numeroCampo.setText(conta == null ? "" : conta.getNumber());
        statusCombo.setValue(conta == null ? StatusConta.ATIVA : conta.getStatus());
        if (conta == null) {
            clienteCombo.setValue(null);
        } else {
            clienteCombo.getItems().stream().filter(c -> c.getId().equals(conta.getCliente().getId()))
                    .findFirst().ifPresent(clienteCombo::setValue);
        }
    }

    @Override
    protected Conta lerFormulario(Conta existente) {
        Cliente cliente = obrigatorio(clienteCombo.getValue(), "Titular");
        String numero = obrigatorio(numeroCampo.getText(), "Número");
        StatusConta status = obrigatorio(statusCombo.getValue(), "Status");
        Conta conta = existente == null ? new Conta() : existente;
        conta.setCliente(cliente);
        conta.setNumber(numero);
        conta.setStatus(status);
        return conta;
    }

    @Override
    protected void criar(Conta conta) {
        contas.criar(conta);
    }

    @Override
    protected void atualizar(Conta conta) {
        contas.atualizar(conta);
    }

    @Override
    protected void remover(Conta conta) {
        contas.excluir(conta.getId());
    }

    @Override
    protected boolean mesmo(Conta a, Conta b) {
        return a.getId().equals(b.getId());
    }
}
