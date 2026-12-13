package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import java.util.StringJoiner;

/**
 * Proporção de cada {@link TipoTransacao} na carga, em pesos inteiros (não precisam somar 100).
 * Formato de texto: {@code normal=70,valor_alto=10,ciclo=10,dispositivo_compartilhado=5,dispositivo_novo=5};
 * tipos omitidos têm peso 0.
 */
public final class MixTransacoes {

    /** Mix usado quando o parâmetro {@code mix} não é informado. */
    public static final MixTransacoes PADRAO = deTexto(
            "normal=70,valor_alto=10,ciclo=10,dispositivo_compartilhado=5,dispositivo_novo=5");

    private final Map<TipoTransacao, Integer> pesos;
    private final int total;

    private MixTransacoes(Map<TipoTransacao, Integer> pesos) {
        this.pesos = Collections.unmodifiableMap(new EnumMap<>(pesos));
        this.total = pesos.values().stream().mapToInt(Integer::intValue).sum();
        if (total <= 0) {
            throw new IllegalArgumentException("o mix precisa de pelo menos um tipo com peso positivo");
        }
    }

    /**
     * Lê o mix no formato {@code tipo=peso,...}.
     *
     * @param texto o mix (ex.: {@code normal=80,ciclo=20})
     * @return o mix
     * @throws IllegalArgumentException se houver tipo desconhecido, item sem {@code =}, peso negativo
     *                                  ou todos os pesos zerados
     */
    public static MixTransacoes deTexto(String texto) {
        Map<TipoTransacao, Integer> pesos = new EnumMap<>(TipoTransacao.class);
        for (String parte : texto.split(",")) {
            if (parte.isBlank()) {
                continue;
            }
            String[] chaveValor = parte.split("=", 2);
            if (chaveValor.length != 2) {
                throw new IllegalArgumentException("item do mix sem '=': " + parte);
            }
            TipoTransacao tipo;
            try {
                tipo = TipoTransacao.deNome(chaveValor[0]);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("tipo de transação desconhecido no mix: " + chaveValor[0], e);
            }
            int peso = Integer.parseInt(chaveValor[1].strip());
            if (peso < 0) {
                throw new IllegalArgumentException("peso negativo no mix: " + parte);
            }
            pesos.put(tipo, peso);
        }
        return new MixTransacoes(pesos);
    }

    /**
     * Peso de um perfil.
     *
     * @param tipo perfil
     * @return o peso, ou 0 se o perfil não está no mix
     */
    public int peso(TipoTransacao tipo) {
        return pesos.getOrDefault(tipo, 0);
    }

    /**
     * Sorteia um tipo com probabilidade proporcional ao peso.
     *
     * @param rnd gerador pseudoaleatório
     * @return o perfil sorteado
     */
    public TipoTransacao sortear(Random rnd) {
        int alvo = rnd.nextInt(total);
        for (TipoTransacao tipo : TipoTransacao.values()) {
            alvo -= peso(tipo);
            if (alvo < 0) {
                return tipo;
            }
        }
        throw new IllegalStateException("inalcançável: soma dos pesos inconsistente");
    }

    @Override
    public String toString() {
        StringJoiner j = new StringJoiner(",");
        for (TipoTransacao tipo : TipoTransacao.values()) {
            if (peso(tipo) > 0) {
                j.add(tipo.nome() + "=" + peso(tipo));
            }
        }
        return j.toString();
    }
}
