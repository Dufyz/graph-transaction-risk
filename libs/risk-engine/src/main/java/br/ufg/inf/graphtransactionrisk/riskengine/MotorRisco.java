package br.ufg.inf.graphtransactionrisk.riskengine;

import br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraCiclo;
import br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraDispositivoCompartilhado;
import br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraDispositivoNovo;
import br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraValorAlto;
import br.ufg.inf.graphtransactionrisk.riskengine.regra.RegraVelocidade;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Avalia transações aplicando um conjunto de {@link Regra regras} em paralelo, com tempo limite.
 *
 * <p>Cálculo ({@code docs/regras-risco.md}):
 * <ul>
 *   <li>cada regra roda em uma tarefa própria no {@link Executor} do motor;</li>
 *   <li>o score é a soma dos pesos das regras que dispararam, limitada a {@value #SCORE_MAXIMO};</li>
 *   <li>a decisão vem de {@link Decisao#paraScore} com os limites do motor (padrão
 *       {@value #LIMITE_REVISAR_PADRAO} e {@value #LIMITE_BLOQUEAR_PADRAO});</li>
 *   <li>uma regra que não termina dentro do tempo limite (padrão 300 ms) ou que lança exceção torna a
 *       avaliação incompleta: o score usa só as regras concluídas, a decisão passa a ser no mínimo
 *       {@link Decisao#REVISAR} e o código {@value #TEMPO_ESGOTADO} é acrescentado às regras.</li>
 * </ul>
 *
 * <p>O motor não guarda estado entre avaliações e pode ser compartilhado por várias threads.
 * O tempo limite não interrompe a regra atrasada: a tarefa continua no executor, mas o seu resultado
 * é ignorado.
 */
public class MotorRisco {

    /** Tempo limite padrão de cada avaliação: 300 ms. */
    public static final Duration TEMPO_LIMITE_PADRAO = Duration.ofMillis(300);

    /** Menor score que leva a {@link Decisao#REVISAR}, por padrão. */
    public static final int LIMITE_REVISAR_PADRAO = 40;

    /** Menor score que leva a {@link Decisao#BLOQUEAR}, por padrão. */
    public static final int LIMITE_BLOQUEAR_PADRAO = 70;

    /** Teto do score: a soma dos pesos é limitada a este valor. */
    public static final int SCORE_MAXIMO = 100;

    /** Código acrescentado a {@link AvaliacaoRisco#regras()} quando a avaliação fica incompleta. */
    public static final String TEMPO_ESGOTADO = "TEMPO_ESGOTADO";

    private static final Executor EXECUTOR_PADRAO = Executors.newVirtualThreadPerTaskExecutor();

    private final List<Regra> regras;
    private final Duration tempoLimite;
    private final int limiteRevisar;
    private final int limiteBloquear;
    private final Executor executor;

    /**
     * Motor com as regras informadas e os parâmetros padrão: tempo limite de 300 ms, limites 40 e 70
     * e um executor de threads virtuais compartilhado.
     *
     * @param regras regras a aplicar, na ordem em que os códigos aparecem no resultado
     * @throws NullPointerException se {@code regras} ou algum elemento for nulo
     */
    public MotorRisco(List<Regra> regras) {
        this(regras, TEMPO_LIMITE_PADRAO, LIMITE_REVISAR_PADRAO, LIMITE_BLOQUEAR_PADRAO, EXECUTOR_PADRAO);
    }

    /**
     * Motor com todos os parâmetros configuráveis.
     *
     * @param regras         regras a aplicar, na ordem em que os códigos aparecem no resultado
     * @param tempoLimite    tempo máximo de espera por cada regra; deve ser positivo
     * @param limiteRevisar  menor score que leva a {@link Decisao#REVISAR}
     * @param limiteBloquear menor score que leva a {@link Decisao#BLOQUEAR}
     * @param executor       onde as regras são executadas
     * @throws NullPointerException     se algum argumento for nulo
     * @throws IllegalArgumentException se o tempo limite não for positivo ou se não valer
     *                                  {@code 0 <= limiteRevisar <= limiteBloquear <= 100}
     */
    public MotorRisco(List<Regra> regras, Duration tempoLimite, int limiteRevisar, int limiteBloquear,
            Executor executor) {
        this.regras = List.copyOf(regras);
        this.tempoLimite = Objects.requireNonNull(tempoLimite, "tempoLimite");
        this.executor = Objects.requireNonNull(executor, "executor");
        if (tempoLimite.isNegative() || tempoLimite.isZero()) {
            throw new IllegalArgumentException("tempoLimite deve ser positivo");
        }
        if (limiteRevisar < 0 || limiteRevisar > limiteBloquear || limiteBloquear > SCORE_MAXIMO) {
            throw new IllegalArgumentException("limites devem respeitar 0 <= revisar <= bloquear <= 100");
        }
        this.limiteRevisar = limiteRevisar;
        this.limiteBloquear = limiteBloquear;
    }

    /**
     * Motor com as cinco regras do catálogo ({@code VELOCIDADE}, {@code VALOR_ALTO},
     * {@code DISPOSITIVO_NOVO}, {@code DISPOSITIVO_COMPARTILHADO} e {@code CICLO}), todas com os
     * parâmetros padrão, e os parâmetros padrão do motor.
     *
     * @param consultas acesso ao grafo usado pelas regras que dependem do histórico
     * @return motor pronto para uso
     */
    public static MotorRisco padrao(ConsultasGrafo consultas) {
        return new MotorRisco(List.of(
                new RegraVelocidade(consultas),
                new RegraValorAlto(),
                new RegraDispositivoNovo(consultas),
                new RegraDispositivoCompartilhado(consultas),
                new RegraCiclo(consultas)));
    }

    /**
     * Regras aplicadas por este motor.
     *
     * @return lista imutável, na ordem de avaliação
     */
    public List<Regra> regras() {
        return regras;
    }

    /**
     * Avalia a transação. Bloqueia a thread chamadora por no máximo o tempo limite (mais o tempo
     * de calcular o resultado) e nunca lança exceção por causa de uma regra.
     *
     * @param transacao transação a avaliar
     * @return score, decisão, códigos das regras que dispararam e se a avaliação foi completa
     * @throws NullPointerException se {@code transacao} for nulo
     */
    public AvaliacaoRisco avaliar(Transacao transacao) {
        Objects.requireNonNull(transacao, "transacao");

        List<CompletableFuture<Resultado>> futuros = regras.stream()
                .map(regra -> executar(regra, transacao))
                .toList();
        CompletableFuture.allOf(futuros.toArray(CompletableFuture[]::new)).join();

        int score = 0;
        boolean completa = true;
        List<String> disparadas = new ArrayList<>();
        for (int i = 0; i < regras.size(); i++) {
            switch (futuros.get(i).join()) {
                case DISPAROU -> {
                    Regra regra = regras.get(i);
                    score += regra.peso();
                    disparadas.add(regra.codigo());
                }
                case NAO_CONCLUIDA -> completa = false;
                case NAO_DISPAROU -> {
                }
            }
        }
        score = Math.min(score, SCORE_MAXIMO);

        Decisao decisao = Decisao.paraScore(score, limiteRevisar, limiteBloquear);
        if (!completa) {
            disparadas.add(TEMPO_ESGOTADO);
            if (decisao == Decisao.APROVAR) {
                decisao = Decisao.REVISAR;
            }
        }
        return new AvaliacaoRisco(transacao.id(), score, decisao, disparadas, completa);
    }

    private CompletableFuture<Resultado> executar(Regra regra, Transacao transacao) {
        return CompletableFuture
                .supplyAsync(() -> regra.dispara(transacao) ? Resultado.DISPAROU : Resultado.NAO_DISPAROU, executor)
                .exceptionally(erro -> Resultado.NAO_CONCLUIDA)
                .completeOnTimeout(Resultado.NAO_CONCLUIDA, tempoLimite.toNanos(), TimeUnit.NANOSECONDS);
    }

    private enum Resultado {
        DISPAROU,
        NAO_DISPAROU,
        NAO_CONCLUIDA
    }
}
