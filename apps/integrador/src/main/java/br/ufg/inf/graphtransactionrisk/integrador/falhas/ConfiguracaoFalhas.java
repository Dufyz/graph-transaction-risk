package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Parâmetros do tratamento de falhas (docs/tratamento-falhas.md): retry com backoff exponencial
 * na rota e reprocessamento periódico da dead-letter.
 *
 * <p>Os padrões somam 200 + 400 + 800 = 1,4 s de espera entre as 4 tentativas (mais o tempo de
 * cada tentativa). O retry bloqueia a única thread de entrega da {@code EscutaRedis}, por isso os
 * valores ficam baixos: o objetivo é atravessar soluços curtos; quedas longas ficam para o
 * reprocessamento.
 *
 * @param retryMax            retentativas depois da primeira tentativa (0 desliga o retry)
 * @param atrasoInicialMs     espera antes da 1ª retentativa
 * @param multiplicador       fator do backoff exponencial (≥ 1)
 * @param atrasoMaximoMs      teto de cada espera
 * @param intervaloReprocessoS intervalo entre dois ciclos de reprocessamento da dead-letter
 * @param limiteReprocesso    tentativas de reprocesso antes de a dead letter virar {@code ABANDONADO}
 */
public record ConfiguracaoFalhas(int retryMax, long atrasoInicialMs, double multiplicador, long atrasoMaximoMs,
                                 long intervaloReprocessoS, int limiteReprocesso) {

    public static final String VAR_RETRY_MAX = "INTEGRADOR_RETRY_MAX";
    public static final String VAR_RETRY_ATRASO_MS = "INTEGRADOR_RETRY_ATRASO_MS";
    public static final String VAR_RETRY_MULTIPLICADOR = "INTEGRADOR_RETRY_MULTIPLICADOR";
    public static final String VAR_RETRY_ATRASO_MAX_MS = "INTEGRADOR_RETRY_ATRASO_MAX_MS";
    public static final String VAR_REPROCESSO_INTERVALO_S = "INTEGRADOR_REPROCESSO_INTERVALO_S";
    public static final String VAR_REPROCESSO_LIMITE = "INTEGRADOR_REPROCESSO_LIMITE";

    /** 3 retentativas, 200 ms × 2 até 2 s; reprocesso a cada 30 s, até 10 vezes. */
    public static final ConfiguracaoFalhas PADRAO = new ConfiguracaoFalhas(3, 200, 2.0, 2_000, 30, 10);

    /**
     * Valida as faixas.
     *
     * @throws IllegalArgumentException se algum valor estiver fora da faixa; a mensagem cita a variável
     *                                  de ambiente correspondente
     */
    public ConfiguracaoFalhas {
        exigir(retryMax >= 0 && retryMax <= 20, VAR_RETRY_MAX, "entre 0 e 20", retryMax);
        exigir(atrasoInicialMs >= 0, VAR_RETRY_ATRASO_MS, "≥ 0", atrasoInicialMs);
        exigir(multiplicador >= 1.0 && Double.isFinite(multiplicador), VAR_RETRY_MULTIPLICADOR, "≥ 1", multiplicador);
        exigir(atrasoMaximoMs >= atrasoInicialMs, VAR_RETRY_ATRASO_MAX_MS, "≥ o atraso inicial (" + VAR_RETRY_ATRASO_MS + ")",
                atrasoMaximoMs);
        exigir(intervaloReprocessoS >= 1, VAR_REPROCESSO_INTERVALO_S, "≥ 1", intervaloReprocessoS);
        exigir(limiteReprocesso >= 1, VAR_REPROCESSO_LIMITE, "≥ 1", limiteReprocesso);
    }

    /**
     * Lê as variáveis {@code INTEGRADOR_*}; variável ausente ou em branco usa o valor de {@link #PADRAO}.
     *
     * @param variaveis nome → valor (ou {@code null}), por exemplo {@code ConfiguracaoMassa::variavel}
     * @return a configuração validada
     * @throws IllegalArgumentException se algum valor não for numérico ou estiver fora da faixa
     */
    public static ConfiguracaoFalhas deAmbiente(UnaryOperator<String> variaveis) {
        Objects.requireNonNull(variaveis, "variaveis");
        ConfiguracaoFalhas p = PADRAO;
        return new ConfiguracaoFalhas(
                inteiroInt(variaveis, VAR_RETRY_MAX, p.retryMax()),
                inteiro(variaveis, VAR_RETRY_ATRASO_MS, p.atrasoInicialMs()),
                decimal(variaveis, VAR_RETRY_MULTIPLICADOR, p.multiplicador()),
                inteiro(variaveis, VAR_RETRY_ATRASO_MAX_MS, p.atrasoMaximoMs()),
                inteiro(variaveis, VAR_REPROCESSO_INTERVALO_S, p.intervaloReprocessoS()),
                inteiroInt(variaveis, VAR_REPROCESSO_LIMITE, p.limiteReprocesso()));
    }

    /**
     * Pior caso da soma das esperas entre as tentativas de um evento, em milissegundos.
     *
     * @return soma das esperas de todas as retentativas, cada uma limitada a {@code atrasoMaximoMs}
     */
    public long esperaTotalMs() {
        long total = 0;
        double atraso = atrasoInicialMs;
        for (int i = 0; i < retryMax; i++) {
            total += (long) Math.min(atraso, atrasoMaximoMs);
            atraso *= multiplicador;
        }
        return total;
    }

    private static long inteiro(UnaryOperator<String> variaveis, String nome, long padrao) {
        String valor = variaveis.apply(nome);
        if (valor == null || valor.isBlank()) {
            return padrao;
        }
        try {
            return Long.parseLong(valor.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(nome + " deve ser um número inteiro: " + valor, e);
        }
    }

    private static int inteiroInt(UnaryOperator<String> variaveis, String nome, int padrao) {
        long valor = inteiro(variaveis, nome, padrao);
        if (valor < Integer.MIN_VALUE || valor > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(nome + " fora da faixa: " + valor);
        }
        return (int) valor;
    }

    private static double decimal(UnaryOperator<String> variaveis, String nome, double padrao) {
        String valor = variaveis.apply(nome);
        if (valor == null || valor.isBlank()) {
            return padrao;
        }
        try {
            return Double.parseDouble(valor.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(nome + " deve ser um número: " + valor, e);
        }
    }

    private static void exigir(boolean condicao, String nome, String regra, Object valor) {
        if (!condicao) {
            throw new IllegalArgumentException(nome + " deve ser " + regra + " (recebido " + valor + ")");
        }
    }
}
