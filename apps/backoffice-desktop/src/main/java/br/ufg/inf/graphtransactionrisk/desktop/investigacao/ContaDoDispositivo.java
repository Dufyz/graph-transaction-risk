package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

/**
 * Conta que usa um dispositivo, como a API a devolve.
 *
 * @param conta identificador da conta na API
 * @param numero número da conta
 * @param titular nome do titular
 */
public record ContaDoDispositivo(String conta, String numero, String titular) {

    /**
     * Texto da conta no desenho da rede.
     *
     * @return texto para mostrar no desenho: número e titular
     */
    public String rotulo() {
        return numero == null || numero.isBlank() ? conta : numero;
    }
}
