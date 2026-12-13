package br.ufg.inf.graphtransactionrisk.api.dto;

import java.util.List;

/** Resultados das consultas de investigação (docs/modelo-grafo.md, seção 7). */
public final class InvestigacaoDto {

    private InvestigacaoDto() { }

    /**
     * Dispositivo usado por várias contas. O {@code fingerprint} é nulo em dispositivos "esboço" que o
     * integrador cria só com o {@code id}; use o {@code id} para consultá-los.
     */
    /**
     * Dispositivo compartilhado (consulta 7.1).
     *
     * @param id          id do dispositivo
     * @param fingerprint impressão digital, nula em dispositivos "esboço"
     * @param qtdContas   quantidade de contas que o usam
     * @param contas      ids das contas
     */
    public record DispositivoCompartilhado(String id, String fingerprint, long qtdContas, List<String> contas) { }

    /** Conta ligada a um dispositivo suspeito, com o titular (se houver). */
    /**
     * Conta de um dispositivo.
     *
     * @param conta   id da conta
     * @param numero  número da conta
     * @param titular nome do titular, se houver
     */
    public record ContaDoDispositivo(String conta, String numero, String titular) { }

    /**
     * Ciclo de transferências. {@code contas} começa na conta de menor id e termina repetindo-a,
     * por isso tem {@code qtdTransferencias + 1} posições.
     */
    /**
     * Ciclo de transferências (consulta 7.2).
     *
     * @param contas            ids das contas, repetindo a primeira no fim
     * @param qtdTransferencias quantidade de transferências do ciclo
     * @param valorTotal        soma dos valores transferidos
     */
    public record Ciclo(List<String> contas, long qtdTransferencias, double valorTotal) { }

    /**
     * Conta-laranja (consulta 7.3).
     *
     * @param conta         id da conta
     * @param qtdOrigens    quantidade de origens distintas que enviam para ela
     * @param totalEntrada  total recebido
     * @param totalSaida    total repassado
     * @param razaoRepasse  saída dividida pela entrada
     */
    public record ContaLaranja(String conta, long qtdOrigens, double totalEntrada, double totalSaida,
            double razaoRepasse) { }
}
