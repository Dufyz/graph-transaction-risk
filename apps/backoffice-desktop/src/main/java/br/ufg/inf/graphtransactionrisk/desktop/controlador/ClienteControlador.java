package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Endereco;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RepositorioGenerico;
import java.util.List;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TextField;

/**
 * Tela de clientes: cadastro, edição e exclusão, com o endereço.
 *
 * <p>Cada operação grava no PostgreSQL e publica o evento {@code customer.*} correspondente.
 */
public class ClienteControlador extends CrudControlador<Cliente> {

    @FXML private TextField nomeCampo;
    @FXML private TextField documentoCampo;
    @FXML private TextField ruaCampo;
    @FXML private TextField numeroCampo;
    @FXML private TextField cidadeCampo;
    @FXML private TextField estadoCampo;
    @FXML private TextField cepCampo;

    private RepositorioGenerico<Cliente, Long> repositorio;

    /**
     * Liga a tela ao repositório.
     *
     * @param repositorio repositório de clientes, que publica os eventos
     */
    public void inicializar(RepositorioGenerico<Cliente, Long> repositorio) {
        this.repositorio = repositorio;
    }

    @Override
    protected void configurarColunas() {
        coluna("Nome", c -> c.getName());
        coluna("Documento", c -> c.getDocument());
        coluna("Cidade", c -> c.getEndereco().getCity() + "/" + c.getEndereco().getState());
        coluna("Cadastro", c -> Formatos.dataHora(c.getCreatedAt()));
    }

    private void coluna(String titulo, java.util.function.Function<Cliente, String> valor) {
        TableColumn<Cliente, String> coluna = new TableColumn<>(titulo);
        coluna.setCellValueFactory(dados -> new SimpleStringProperty(valor.apply(dados.getValue())));
        tabela.getColumns().add(coluna);
    }

    @Override
    protected List<Cliente> carregar() {
        return repositorio.consultar("select c from Cliente c join fetch c.endereco order by c.name");
    }

    @Override
    protected void preencher(Cliente cliente) {
        nomeCampo.setText(cliente == null ? "" : cliente.getName());
        documentoCampo.setText(cliente == null ? "" : cliente.getDocument());
        Endereco e = cliente == null ? null : cliente.getEndereco();
        ruaCampo.setText(e == null ? "" : e.getStreet());
        numeroCampo.setText(e == null ? "" : e.getNumber());
        cidadeCampo.setText(e == null ? "" : e.getCity());
        estadoCampo.setText(e == null ? "" : e.getState());
        cepCampo.setText(e == null ? "" : e.getZipCode());
    }

    @Override
    protected Cliente lerFormulario(Cliente existente) {
        String nome = obrigatorio(nomeCampo.getText(), "Nome");
        String documento = obrigatorio(documentoCampo.getText(), "Documento");
        String rua = obrigatorio(ruaCampo.getText(), "Rua");
        String numero = obrigatorio(numeroCampo.getText(), "Número");
        String cidade = obrigatorio(cidadeCampo.getText(), "Cidade");
        String estado = obrigatorio(estadoCampo.getText(), "UF");
        String cep = obrigatorio(cepCampo.getText(), "CEP");
        if (estado.length() != 2) {
            throw new IllegalArgumentException("A UF deve ter 2 letras.");
        }
        Cliente cliente = existente == null ? new Cliente() : existente;
        Endereco endereco = cliente.getEndereco() == null ? new Endereco() : cliente.getEndereco();
        endereco.setStreet(rua);
        endereco.setNumber(numero);
        endereco.setCity(cidade);
        endereco.setState(estado.toUpperCase());
        endereco.setZipCode(cep);
        cliente.setName(nome);
        cliente.setDocument(documento);
        cliente.setEndereco(endereco);
        return cliente;
    }

    @Override
    protected void criar(Cliente cliente) {
        repositorio.criar(cliente);
    }

    @Override
    protected void atualizar(Cliente cliente) {
        repositorio.atualizar(cliente);
    }

    @Override
    protected void remover(Cliente cliente) {
        repositorio.excluir(cliente.getId());
    }

    @Override
    protected boolean mesmo(Cliente a, Cliente b) {
        return a.getId().equals(b.getId());
    }
}
