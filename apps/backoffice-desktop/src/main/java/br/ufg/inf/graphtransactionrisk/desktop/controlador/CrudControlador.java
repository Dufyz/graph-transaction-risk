package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import java.util.List;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TableView;

/**
 * Base das telas de CRUD (tabela à esquerda e formulário à direita).
 *
 * <p>Concentra o que é comum: a seleção da tabela preenche o formulário, salvar cria ou atualiza,
 * excluir pede confirmação e qualquer erro vira um alerta para o usuário. As subclasses só dizem
 * quais colunas mostrar, como ler o formulário e qual repositório chamar.
 *
 * @param <T> entidade exibida na tabela
 */
abstract class CrudControlador<T> {

    @FXML
    protected TableView<T> tabela;

    protected T selecionado;

    @FXML
    void initialize() {
        configurarColunas();
        tabela.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        tabela.getSelectionModel().selectedItemProperty().addListener((obs, antigo, novo) -> {
            if (!permiteEdicao()) {
                return;
            }
            selecionado = novo;
            preencher(novo);
        });
    }

    /**
     * Recarrega as opções do formulário e a tabela, mantendo a seleção quando o registro ainda existe.
     */
    public void recarregar() {
        T anterior = selecionado;
        executar(() -> {
            recarregarOpcoes();
            tabela.setItems(FXCollections.observableArrayList(carregar()));
            if (anterior != null) {
                tabela.getItems().stream().filter(item -> mesmo(item, anterior)).findFirst()
                        .ifPresent(item -> tabela.getSelectionModel().select(item));
            }
        });
    }

    @FXML
    void novo() {
        tabela.getSelectionModel().clearSelection();
        selecionado = null;
        preencher(null);
    }

    @FXML
    void salvar() {
        executar(() -> {
            T alvo = selecionado;
            T lido = lerFormulario(alvo);
            if (alvo == null) {
                criar(lido);
            } else {
                atualizar(lido);
            }
            selecionado = null;
            recarregar();
            preencher(null);
        });
    }

    @FXML
    void excluir() {
        if (selecionado == null) {
            alerta(Alert.AlertType.INFORMATION, "Selecione um registro na tabela para excluir.");
            return;
        }
        Alert confirmacao = new Alert(Alert.AlertType.CONFIRMATION, "Excluir o registro selecionado?",
                ButtonType.YES, ButtonType.NO);
        confirmacao.setHeaderText(null);
        if (confirmacao.showAndWait().orElse(ButtonType.NO) != ButtonType.YES) {
            return;
        }
        executar(() -> {
            remover(selecionado);
            selecionado = null;
            recarregar();
            preencher(null);
        });
    }

    /**
     * Executa a ação e mostra um alerta se ela falhar: aviso para dado inválido ({@link IllegalArgumentException}) e erro para o resto.
     *
     * @param acao operação a executar
     */
    protected void executar(Runnable acao) {
        try {
            acao.run();
        } catch (IllegalArgumentException e) {
            alerta(Alert.AlertType.WARNING, e.getMessage());
        } catch (RuntimeException e) {
            Throwable causa = e;
            while (causa.getCause() != null) {
                causa = causa.getCause();
            }
            alerta(Alert.AlertType.ERROR, "Operação não concluída: " + causa.getMessage());
        }
    }

    protected static void alerta(Alert.AlertType tipo, String mensagem) {
        Alert alerta = new Alert(tipo, mensagem);
        alerta.setHeaderText(null);
        alerta.showAndWait();
    }

    /**
     * Exige um texto preenchido.
     *
     * @param valor texto digitado
     * @param campo nome do campo, usado na mensagem de erro
     * @return o texto sem espaços nas pontas
     * @throws IllegalArgumentException se o texto for nulo ou estiver em branco
     */
    protected static String obrigatorio(String valor, String campo) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException("Preencha o campo \"" + campo + "\".");
        }
        return valor.strip();
    }

    /**
     * Exige uma opção selecionada.
     *
     * @param valor opção escolhida
     * @param campo nome do campo, usado na mensagem de erro
     * @param <V> tipo da opção
     * @return o próprio valor
     * @throws IllegalArgumentException se nada foi selecionado
     */
    protected static <V> V obrigatorio(V valor, String campo) {
        if (valor == null) {
            throw new IllegalArgumentException("Selecione o campo \"" + campo + "\".");
        }
        return valor;
    }

    /**
     * Recarrega listas auxiliares do formulário (por exemplo, as contas de uma transação). Por padrão não faz nada.
     */
    protected void recarregarOpcoes() {
    }

    /**
     * Diz se selecionar uma linha preenche o formulário para edição. As transações não são editáveis.
     *
     * @return {@code true} por padrão
     */
    protected boolean permiteEdicao() {
        return true;
    }

    /**
     * Cria as colunas da tabela.
     */
    protected abstract void configurarColunas();

    /**
     * Consulta os registros mostrados na tabela.
     *
     * @return registros em ordem de exibição
     */
    protected abstract List<T> carregar();

    /**
     * Preenche o formulário com a entidade, ou limpa-o quando ela é nula.
     *
     * @param entidade registro selecionado, ou {@code null}
     */
    protected abstract void preencher(T entidade);

    /**
     * Lê o formulário e valida os campos.
     *
     * @param existente registro em edição, ou {@code null} para um novo
     * @return entidade pronta para gravar
     * @throws IllegalArgumentException se algum campo estiver inválido
     */
    protected abstract T lerFormulario(T existente);

    /**
     * Grava um registro novo.
     *
     * @param entidade registro lido do formulário
     */
    protected abstract void criar(T entidade);

    /**
     * Grava as alterações de um registro existente.
     *
     * @param entidade registro lido do formulário
     */
    protected abstract void atualizar(T entidade);

    /**
     * Exclui o registro.
     *
     * @param entidade registro selecionado
     */
    protected abstract void remover(T entidade);

    /**
     * Compara dois registros pela chave, para manter a seleção depois de recarregar.
     *
     * @param a um registro
     * @param b outro registro
     * @return {@code true} se forem o mesmo registro
     */
    protected abstract boolean mesmo(T a, T b);
}
