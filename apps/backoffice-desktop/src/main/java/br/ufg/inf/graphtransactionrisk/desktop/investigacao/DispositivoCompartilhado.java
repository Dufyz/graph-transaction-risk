package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

import java.util.List;

/**
 * Dispositivo usado por várias contas, como a API o devolve.
 *
 * @param id identificador do dispositivo na API
 * @param fingerprint impressão digital do dispositivo
 * @param qtdContas quantidade de contas que o usam
 * @param contas identificadores dessas contas
 */
public record DispositivoCompartilhado(String id, String fingerprint, long qtdContas, List<String> contas) {

    /**
     * Nome pelo qual o dispositivo aparece na tela.
     *
     * @return o fingerprint, ou o id quando o fingerprint não veio
     */
    public String identificador() {
        return fingerprint == null || fingerprint.isBlank() ? id : fingerprint;
    }

    /**
     * Contas que usam o dispositivo.
     *
     * @return identificadores das contas; nunca nulo
     */
    public List<String> contas() {
        return contas == null ? List.of() : contas;
    }
}
