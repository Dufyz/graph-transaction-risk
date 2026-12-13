package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RepositorioGenerico;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.TransacaoServico;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TextField;

/**
 * Tela de transações. Só permite registrar: uma transação não é alterada nem excluída.
 *
 * <p>O registro passa pelo {@link br.ufg.inf.graphtransactionrisk.desktop.repositorio.TransacaoServico}, que também mantém o vínculo conta-dispositivo.
 */
public class TransacaoControlador extends CrudControlador<Transacao> {

    @FXML private ComboBox<Conta> origemCombo;
    @FXML private ComboBox<Conta> destinoCombo;
    @FXML private TextField valorCampo;
    @FXML private ComboBox<String> canalCombo;
    @FXML private ComboBox<Dispositivo> dispositivoCombo;

    private RepositorioGenerico<Transacao, Long> transacoes;
    private TransacaoServico servico;
    private RepositorioGenerico<Conta, Long> contas;
    private RepositorioGenerico<Dispositivo, Long> dispositivos;

    /**
     * Liga a tela aos repositórios e ao serviço.
     *
     * @param transacoes repositório usado para listar as transações
     * @param servico serviço que registra a transação e publica os eventos
     * @param contas repositório usado para listar as contas de origem e destino
     * @param dispositivos repositório usado para listar os dispositivos
     */
    public void inicializar(RepositorioGenerico<Transacao, Long> transacoes, TransacaoServico servico,
                            RepositorioGenerico<Conta, Long> contas,
                            RepositorioGenerico<Dispositivo, Long> dispositivos) {
        this.transacoes = transacoes;
        this.servico = servico;
        this.contas = contas;
        this.dispositivos = dispositivos;
    }

    @Override
    @FXML
    void initialize() {
        super.initialize();
        origemCombo.setConverter(Formatos.conversor(Conta::getNumber));
        destinoCombo.setConverter(Formatos.conversor(Conta::getNumber));
        dispositivoCombo.setConverter(Formatos.conversor(Dispositivo::getFingerprint));
        canalCombo.setItems(FXCollections.observableArrayList("app", "web", "caixa eletrônico", "agência"));
    }

    @Override
    protected boolean permiteEdicao() {
        return false;
    }

    @Override
    protected void configurarColunas() {
        coluna("Data", t -> Formatos.dataHora(t.getTimestamp()));
        coluna("Origem", t -> t.getOrigem().getNumber());
        coluna("Destino", t -> t.getDestino().getNumber());
        coluna("Valor", t -> t.getAmount().toPlainString() + " " + t.getCurrency());
        coluna("Canal", Transacao::getChannel);
    }

    private void coluna(String titulo, Function<Transacao, String> valor) {
        TableColumn<Transacao, String> coluna = new TableColumn<>(titulo);
        coluna.setCellValueFactory(dados -> new SimpleStringProperty(valor.apply(dados.getValue())));
        tabela.getColumns().add(coluna);
    }

    @Override
    protected void recarregarOpcoes() {
        List<Conta> listaContas = contas.consultar("select c from Conta c order by c.number");
        origemCombo.setItems(FXCollections.observableArrayList(listaContas));
        destinoCombo.setItems(FXCollections.observableArrayList(listaContas));
        dispositivoCombo.setItems(FXCollections.observableArrayList(
                dispositivos.consultar("select d from Dispositivo d order by d.fingerprint")));
    }

    @Override
    protected List<Transacao> carregar() {
        return transacoes.consultar(
                "select t from Transacao t join fetch t.origem join fetch t.destino order by t.timestamp desc");
    }

    @Override
    protected void preencher(Transacao transacao) {
        origemCombo.setValue(null);
        destinoCombo.setValue(null);
        dispositivoCombo.setValue(null);
        canalCombo.setValue(null);
        valorCampo.setText("");
    }

    @Override
    protected Transacao lerFormulario(Transacao existente) {
        Conta origem = obrigatorio(origemCombo.getValue(), "Conta de origem");
        Conta destino = obrigatorio(destinoCombo.getValue(), "Conta de destino");
        String canal = obrigatorio(canalCombo.getValue(), "Canal");
        String textoValor = obrigatorio(valorCampo.getText(), "Valor");
        if (origem.getId().equals(destino.getId())) {
            throw new IllegalArgumentException("A conta de origem e a de destino devem ser diferentes.");
        }
        BigDecimal valor = lerValor(textoValor);
        Transacao transacao = new Transacao();
        transacao.setOrigem(origem);
        transacao.setDestino(destino);
        transacao.setAmount(valor);
        transacao.setChannel(canal);
        transacao.setDispositivo(dispositivoCombo.getValue());
        return transacao;
    }

    /**
     * Converte o valor digitado, aceitando vírgula ou ponto, para duas casas decimais.
     *
     * @param texto valor digitado, por exemplo {@code 1500,00}
     * @return valor arredondado para duas casas
     * @throws IllegalArgumentException se não for número ou for menor que 0,01
     */
    static BigDecimal lerValor(String texto) {
        BigDecimal valor;
        try {
            valor = new BigDecimal(texto.strip().replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Valor inválido: use números, por exemplo 1500,00.");
        }
        BigDecimal arredondado = valor.setScale(2, RoundingMode.HALF_UP);
        if (arredondado.signum() <= 0) {
            throw new IllegalArgumentException("O valor deve ser de pelo menos 0,01.");
        }
        return arredondado;
    }

    @Override
    protected void criar(Transacao transacao) {
        servico.registrar(transacao);
    }

    @Override
    protected void atualizar(Transacao transacao) {
        throw new UnsupportedOperationException("Transações não podem ser alteradas.");
    }

    @Override
    protected void remover(Transacao transacao) {
        throw new UnsupportedOperationException("Transações não podem ser excluídas.");
    }

    @Override
    protected boolean mesmo(Transacao a, Transacao b) {
        return a.getId().equals(b.getId());
    }
}
