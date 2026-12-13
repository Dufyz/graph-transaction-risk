package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.RepositorioGenerico;
import java.util.List;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.fxml.FXML;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TextField;

/**
 * Tela de dispositivos. Dispositivos podem ser criados e editados, mas não excluídos, porque o esquema de eventos não tem {@code device.deleted} do lado do desktop.
 */
public class DispositivoControlador extends CrudControlador<Dispositivo> {

    @FXML private TextField fingerprintCampo;
    @FXML private TextField sistemaCampo;

    private RepositorioGenerico<Dispositivo, Long> repositorio;

    /**
     * Liga a tela ao repositório.
     *
     * @param repositorio repositório de dispositivos, que publica os eventos
     */
    public void inicializar(RepositorioGenerico<Dispositivo, Long> repositorio) {
        this.repositorio = repositorio;
    }

    @Override
    protected void configurarColunas() {
        coluna("Identificador", Dispositivo::getFingerprint);
        coluna("Sistema", d -> d.getOs() == null ? "" : d.getOs());
        coluna("Visto pela 1ª vez", d -> Formatos.dataHora(d.getFirstSeenAt()));
    }

    private void coluna(String titulo, Function<Dispositivo, String> valor) {
        TableColumn<Dispositivo, String> coluna = new TableColumn<>(titulo);
        coluna.setCellValueFactory(dados -> new SimpleStringProperty(valor.apply(dados.getValue())));
        tabela.getColumns().add(coluna);
    }

    @Override
    protected List<Dispositivo> carregar() {
        return repositorio.consultar("select d from Dispositivo d order by d.fingerprint");
    }

    @Override
    protected void preencher(Dispositivo dispositivo) {
        fingerprintCampo.setText(dispositivo == null ? "" : dispositivo.getFingerprint());
        sistemaCampo.setText(dispositivo == null || dispositivo.getOs() == null ? "" : dispositivo.getOs());
    }

    @Override
    protected Dispositivo lerFormulario(Dispositivo existente) {
        String fingerprint = obrigatorio(fingerprintCampo.getText(), "Identificador");
        String sistema = sistemaCampo.getText() == null ? "" : sistemaCampo.getText().strip();
        Dispositivo dispositivo = existente == null ? new Dispositivo() : existente;
        dispositivo.setFingerprint(fingerprint);
        dispositivo.setOs(sistema.isEmpty() ? null : sistema);
        return dispositivo;
    }

    @Override
    protected void criar(Dispositivo dispositivo) {
        repositorio.criar(dispositivo);
    }

    @Override
    protected void atualizar(Dispositivo dispositivo) {
        repositorio.atualizar(dispositivo);
    }

    @Override
    protected void remover(Dispositivo dispositivo) {
        repositorio.excluir(dispositivo.getId());
    }

    @Override
    protected boolean mesmo(Dispositivo a, Dispositivo b) {
        return a.getId().equals(b.getId());
    }
}
