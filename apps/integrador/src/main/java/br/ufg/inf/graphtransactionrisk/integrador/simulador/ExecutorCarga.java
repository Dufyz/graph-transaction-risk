package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * Dispara as requisições de uma fase de medição, em uma de duas formas:
 *
 * <ul>
 *   <li><b>Taxa fixa</b> (laço aberto): a requisição {@code k} é agendada para {@code inicio + k / taxa},
 *       seja qual for o tempo de resposta das anteriores, cada uma em uma thread virtual. A latência é
 *       medida a partir do instante <i>agendado</i>: se o servidor atrasa e o cliente envia com atraso,
 *       esse atraso entra na medida. Isso evita a "omissão coordenada", em que um servidor lento faz o
 *       cliente enviar menos e os percentis parecem melhores do que são.</li>
 *   <li><b>Concorrência fixa</b> (laço fechado): {@code clientes} threads enviam uma requisição depois
 *       da outra, cada uma esperando a resposta da anterior. Mede o throughput máximo e a latência sob
 *       saturação.</li>
 * </ul>
 */
public final class ExecutorCarga {

    /** Quem efetivamente avalia uma transação (o cliente HTTP, ou um falso nos testes). */
    @FunctionalInterface
    public interface Avaliador {
        /**
         * Avalia uma transação e mede o tempo.
         *
         * @param transacao     transação a avaliar
         * @param agendadoNanos instante agendado ({@link System#nanoTime()}), início da latência
         * @return a amostra, também em caso de erro
         */
        Amostra avaliar(TransacaoSimulada transacao, long agendadoNanos);
    }

    /**
     * Amostras de uma fase e quanto tempo ela levou do primeiro envio à última resposta.
     *
     * @param nome      nome da fase (ex.: {@code taxa-50})
     * @param descricao carga aplicada, para o relatório
     * @param amostras  uma por requisição
     * @param duracao   do primeiro envio à última resposta
     */
    public record ResultadoFase(String nome, String descricao, List<Amostra> amostras, Duration duracao) {

        /**
         * Requisições por segundo na fase.
         *
         * @return amostras divididas pela duração, ou 0 se a duração for zero
         */
        public double throughput() {
            double segundos = duracao.toNanos() / 1e9;
            return segundos > 0 ? amostras.size() / segundos : 0;
        }
    }

    private final Avaliador avaliador;

    /**
     * Executor que usa o {@code avaliador} em cada requisição.
     *
     * @param avaliador quem envia cada requisição (normalmente o {@link ClienteAvaliacao})
     */
    public ExecutorCarga(Avaliador avaliador) {
        this.avaliador = Objects.requireNonNull(avaliador, "avaliador");
    }

    /**
     * Laço aberto: {@code taxaPorSegundo} requisições por segundo, uma para cada transação.
     *
     * @param nome           nome da fase
     * @param transacoes     transações, já gravadas no grafo
     * @param taxaPorSegundo taxa de envio
     * @return as amostras da fase, depois de todas as respostas
     * @throws IllegalArgumentException se a taxa não for positiva
     */
    public ResultadoFase taxaFixa(String nome, List<TransacaoSimulada> transacoes, int taxaPorSegundo) {
        if (taxaPorSegundo <= 0) {
            throw new IllegalArgumentException("taxaPorSegundo deve ser positiva");
        }
        long intervalo = 1_000_000_000L / taxaPorSegundo;
        ConcurrentLinkedQueue<Amostra> amostras = new ConcurrentLinkedQueue<>();
        long inicio = System.nanoTime() + 20_000_000L; // pequena folga para o primeiro agendamento
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int k = 0; k < transacoes.size(); k++) {
                long agendado = inicio + k * intervalo;
                esperarAte(agendado);
                TransacaoSimulada transacao = transacoes.get(k);
                threads.execute(() -> amostras.add(avaliador.avaliar(transacao, agendado)));
            }
        } // close() espera todas as requisições terminarem
        Duration duracao = Duration.ofNanos(System.nanoTime() - inicio);
        return new ResultadoFase(nome, taxaPorSegundo + " req/s, laço aberto", new ArrayList<>(amostras), duracao);
    }

    /**
     * Laço fechado: {@code clientes} threads dividem as transações, uma requisição por vez cada.
     *
     * @param nome       nome da fase
     * @param transacoes transações, já gravadas no grafo
     * @param clientes   número de threads
     * @return as amostras da fase, depois de todas as respostas
     * @throws IllegalArgumentException se {@code clientes} não for positivo
     */
    public ResultadoFase concorrenciaFixa(String nome, List<TransacaoSimulada> transacoes, int clientes) {
        if (clientes <= 0) {
            throw new IllegalArgumentException("clientes deve ser positivo");
        }
        ConcurrentLinkedQueue<Amostra> amostras = new ConcurrentLinkedQueue<>();
        AtomicInteger proxima = new AtomicInteger();
        long inicio = System.nanoTime();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int c = 0; c < clientes; c++) {
                threads.execute(() -> {
                    int i;
                    while ((i = proxima.getAndIncrement()) < transacoes.size()) {
                        amostras.add(avaliador.avaliar(transacoes.get(i), System.nanoTime()));
                    }
                });
            }
        }
        Duration duracao = Duration.ofNanos(System.nanoTime() - inicio);
        return new ResultadoFase(nome, clientes + " cliente(s), laço fechado", new ArrayList<>(amostras), duracao);
    }

    private static void esperarAte(long instanteNanos) {
        long falta;
        while ((falta = instanteNanos - System.nanoTime()) > 0) {
            LockSupport.parkNanos(falta);
        }
    }
}
