package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.util.Arrays;
import java.util.Collection;

/**
 * Percentis de uma série de valores (em milissegundos), pelo método do posto mais próximo
 * (nearest-rank): o percentil {@code p} é o menor valor que tem pelo menos {@code p}% das amostras
 * menores ou iguais a ele. Sem interpolação, então o resultado é sempre uma amostra real.
 */
public final class Estatisticas {

    private final double[] ordenados;

    private Estatisticas(double[] valores) {
        this.ordenados = valores;
        Arrays.sort(ordenados);
    }

    /**
     * Ignora valores {@code NaN} (ex.: amostras sem cabeçalho {@code Server-Timing}).
     *
     * @param valores valores em milissegundos
     * @return as estatísticas da série
     */
    public static Estatisticas de(Collection<Double> valores) {
        return new Estatisticas(valores.stream().filter(v -> !v.isNaN()).mapToDouble(Double::doubleValue).toArray());
    }

    /**
     * Quantidade de valores considerados.
     *
     * @return número de valores, sem os {@code NaN}
     */
    public int quantidade() {
        return ordenados.length;
    }

    /**
     * Se a série não tem valores.
     *
     * @return {@code true} sem valores
     */
    public boolean vazia() {
        return ordenados.length == 0;
    }

    /**
     * Percentil {@code p} (0 &lt; p ≤ 100), ou {@code NaN} sem amostras.
     *
     * @param p percentil desejado
     * @return o valor do percentil (uma amostra real)
     * @throws IllegalArgumentException se {@code p} estiver fora de (0, 100]
     */
    public double percentil(double p) {
        if (p <= 0 || p > 100) {
            throw new IllegalArgumentException("percentil fora de (0, 100]: " + p);
        }
        if (vazia()) {
            return Double.NaN;
        }
        int posto = (int) Math.ceil(p / 100.0 * ordenados.length);
        return ordenados[Math.max(posto, 1) - 1];
    }

    /**
     * Maior valor.
     *
     * @return o máximo, ou {@code NaN} sem amostras
     */
    public double maximo() {
        return vazia() ? Double.NaN : ordenados[ordenados.length - 1];
    }

    /**
     * Média aritmética.
     *
     * @return a média, ou {@code NaN} sem amostras
     */
    public double media() {
        return vazia() ? Double.NaN : Arrays.stream(ordenados).average().orElseThrow();
    }

    /**
     * Fração das amostras estritamente acima de {@code limite} (0 a 1).
     *
     * @param limite valor de corte, em ms
     * @return a fração, ou {@code NaN} sem amostras
     */
    public double fracaoAcimaDe(double limite) {
        if (vazia()) {
            return Double.NaN;
        }
        return Arrays.stream(ordenados).filter(v -> v > limite).count() / (double) ordenados.length;
    }
}
