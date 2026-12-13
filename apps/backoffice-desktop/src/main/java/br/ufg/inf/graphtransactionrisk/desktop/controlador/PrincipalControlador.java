package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.investigacao.ClienteInvestigacao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.ConversoresEvento;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.PublicadorEventos;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RepositorioGenerico;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RevisaoServico;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.TransacaoServico;
import jakarta.persistence.EntityManagerFactory;
import javafx.fxml.FXML;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;

/**
 * Janela principal: reúne as abas (clientes, contas, dispositivos, transações, fila de revisão e investigação) e recarrega a aba que o usuário abre.
 */
public class PrincipalControlador {

    @FXML private TabPane abas;
    @FXML private Tab clientesAba;
    @FXML private Tab contasAba;
    @FXML private Tab dispositivosAba;
    @FXML private Tab transacoesAba;
    @FXML private Tab revisaoAba;
    @FXML private Tab investigacaoAba;
    @FXML private ClienteControlador clientesController;
    @FXML private ContaControlador contasController;
    @FXML private DispositivoControlador dispositivosController;
    @FXML private TransacaoControlador transacoesController;
    @FXML private RevisaoControlador revisaoController;
    @FXML private InvestigacaoControlador investigacaoController;

    /**
     * Cria os repositórios e serviços e entrega a cada aba o que ela usa.
     *
     * @param fabrica fábrica de persistência do PostgreSQL
     * @param publicador destino dos eventos publicados pelas telas
     * @param investigacao cliente da API de investigação
     */
    public void inicializar(EntityManagerFactory fabrica, PublicadorEventos publicador,
                           ClienteInvestigacao investigacao) {
        var clientes = new RepositorioGenerico<Cliente, Long>(fabrica, Cliente.class,
                ConversoresEvento.CLIENTE, publicador);
        var contas = new RepositorioGenerico<Conta, Long>(fabrica, Conta.class,
                ConversoresEvento.CONTA, publicador);
        var dispositivos = new RepositorioGenerico<Dispositivo, Long>(fabrica, Dispositivo.class,
                ConversoresEvento.DISPOSITIVO, publicador);
        var transacoes = new RepositorioGenerico<Transacao, Long>(fabrica, Transacao.class,
                ConversoresEvento.TRANSACAO, publicador);

        clientesController.inicializar(clientes);
        contasController.inicializar(contas, clientes);
        dispositivosController.inicializar(dispositivos);
        transacoesController.inicializar(transacoes, new TransacaoServico(fabrica, publicador), contas, dispositivos);

        revisaoController.inicializar(new RevisaoServico(fabrica, publicador));
        investigacaoController.inicializar(investigacao);

        abas.getSelectionModel().selectedItemProperty().addListener((obs, antiga, nova) -> recarregar(nova));
        recarregar(abas.getSelectionModel().getSelectedItem());
    }

    private void recarregar(Tab aba) {
        if (aba == clientesAba) {
            clientesController.recarregar();
        } else if (aba == contasAba) {
            contasController.recarregar();
        } else if (aba == dispositivosAba) {
            dispositivosController.recarregar();
        } else if (aba == transacoesAba) {
            transacoesController.recarregar();
        } else if (aba == revisaoAba) {
            revisaoController.recarregar();
        } else if (aba == investigacaoAba) {
            investigacaoController.buscar();
        }
    }
}
