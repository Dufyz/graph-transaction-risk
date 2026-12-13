package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;

/**
 * Ressincronização: reenvia as dead letters {@link StatusDeadLetter#PENDENTE} pela rota normal
 * ({@value EscutaRedis#DESTINO}), com o JSON original, o canal original e o header
 * {@value EncaminhadorDlq#HEADER_DLQ_ID}.
 *
 * <ul>
 *   <li><b>Sucesso</b>: a troca termina com o header {@value #HEADER_RESULTADO} em {@link #SUCESSO}
 *       ({@code APLICADO}, {@code OBSOLETO} ou {@code DUPLICADO}); a linha vira
 *       {@link StatusDeadLetter#REPROCESSADO}. A idempotência da rota ({@code processed_event} e
 *       {@code id_mapping.last_occurred_at}) garante que reprocessar não duplica nem sobrescreve um
 *       dado mais novo.</li>
 *   <li><b>Falha</b>: a mesma linha é atualizada ({@code reprocessos + 1} e o erro novo). Continua
 *       {@code PENDENTE}, vira {@code ABANDONADO} ao atingir o limite de reprocessos, ou
 *       {@code INVALIDO} se a falha agora for de dado. Na primeira falha transitória o ciclo para:
 *       o destino provavelmente continua fora, e as demais ficam para o próximo ciclo.</li>
 *   <li>Dead letters {@code INVALIDO} nunca são lidas aqui.</li>
 * </ul>
 *
 * <p>Ciclos: um logo na partida e depois a cada intervalo ({@link #iniciar(Duration)}), em uma
 * thread própria. Um ciclo nunca roda junto com outro (trava com {@code tryLock}: uma chamada
 * durante um ciclo em andamento é ignorada). Exceções do ciclo são registradas e não cancelam o
 * agendamento.
 */
public final class Reprocessador implements AutoCloseable {

    /** Header que a rota preenche com o resultado da escrita. */
    public static final String HEADER_RESULTADO = "resultado";

    /** Resultados que contam como evento tratado. */
    public static final Set<String> SUCESSO = Set.of("APLICADO", "OBSOLETO", "DUPLICADO");

    /** Dead letters lidas por ciclo. */
    static final int LOTE = 100;

    private static final System.Logger LOG = System.getLogger(Reprocessador.class.getName());

    private final RepositorioDeadLetter repositorio;
    private final ProducerTemplate produtor;
    private final int limiteReprocesso;
    private final ReentrantLock emAndamento = new ReentrantLock();

    // protegidos por "this"
    private ScheduledExecutorService agendador;
    private boolean fechado;

    /**
     * Resultado de um ciclo. {@code executado} é falso se outro ciclo já estava em andamento.
     *
     * @param executado     se o ciclo rodou
     * @param reprocessados dead letters marcadas como {@code REPROCESSADO}
     * @param falhas        reprocessos que falharam neste ciclo
     */
    public record Resumo(boolean executado, int reprocessados, int falhas) {
    }

    /**
     * Reprocessador ainda não agendado; o agendamento começa em {@link #iniciar(Duration)}.
     *
     * @param repositorio      dead letters a reprocessar
     * @param camel           contexto com a rota {@value EscutaRedis#DESTINO}
     * @param limiteReprocesso reprocessos com falha antes de virar {@code ABANDONADO}
     * @throws IllegalArgumentException se {@code limiteReprocesso} for menor que 1
     */
    public Reprocessador(RepositorioDeadLetter repositorio, CamelContext camel, int limiteReprocesso) {
        this(repositorio, Objects.requireNonNull(camel, "camel").createProducerTemplate(), limiteReprocesso);
    }

    /** Para testes: recebe o ProducerTemplate pronto. */
    Reprocessador(RepositorioDeadLetter repositorio, ProducerTemplate produtor, int limiteReprocesso) {
        if (limiteReprocesso < 1) {
            throw new IllegalArgumentException("limiteReprocesso deve ser ≥ 1: " + limiteReprocesso);
        }
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio");
        this.produtor = Objects.requireNonNull(produtor, "produtor");
        this.limiteReprocesso = limiteReprocesso;
    }

    /**
     * Agenda um ciclo imediato e depois um a cada {@code intervalo} (contado do fim do anterior).
     *
     * @param intervalo intervalo entre ciclos; deve ser positivo
     * @throws IllegalStateException    se já foi iniciado ou fechado
     * @throws IllegalArgumentException se {@code intervalo} não for positivo
     */
    public synchronized void iniciar(Duration intervalo) {
        Objects.requireNonNull(intervalo, "intervalo");
        if (fechado) {
            throw new IllegalStateException("Reprocessador já foi fechado");
        }
        if (agendador != null) {
            throw new IllegalStateException("Reprocessador já foi iniciado");
        }
        if (intervalo.isNegative() || intervalo.isZero()) {
            throw new IllegalArgumentException("intervalo deve ser positivo: " + intervalo);
        }
        agendador = Executors.newSingleThreadScheduledExecutor(tarefa -> {
            Thread t = new Thread(tarefa, "reprocessador-dlq");
            t.setDaemon(true);
            return t;
        });
        agendador.scheduleWithFixedDelay(this::cicloAgendado, 0, intervalo.toMillis(), TimeUnit.MILLISECONDS);
        LOG.log(System.Logger.Level.INFO, "Reprocessamento da DLQ a cada {0} s (limite de {1} reprocessos)",
                intervalo.toSeconds(), limiteReprocesso);
    }

    private void cicloAgendado() {
        try {
            reprocessarPendentes();
        } catch (RuntimeException e) {
            // uma exceção aqui cancelaria o agendamento
            LOG.log(System.Logger.Level.ERROR, "Falha inesperada no ciclo de reprocessamento: " + e, e);
        }
    }

    /**
     * Um ciclo: reenvia até {@value #LOTE} pendentes, da mais antiga para a mais nova.
     *
     * @return o resumo do ciclo; {@code executado} falso se outro ciclo estava em andamento
     */
    public Resumo reprocessarPendentes() {
        if (!emAndamento.tryLock()) {
            LOG.log(System.Logger.Level.DEBUG, "Reprocessamento já em andamento; ciclo ignorado");
            return new Resumo(false, 0, 0);
        }
        try {
            return ciclo();
        } finally {
            emAndamento.unlock();
        }
    }

    private Resumo ciclo() {
        List<DeadLetter> pendentes;
        try {
            pendentes = repositorio.pendentes(LOTE);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Não foi possível listar as dead letters pendentes: " + e);
            return new Resumo(true, 0, 0);
        }
        int reprocessados = 0;
        int falhas = 0;
        for (DeadLetter dl : pendentes) {
            try {
                Exchange troca = reenviar(dl);
                String resultado = troca.getMessage().getHeader(HEADER_RESULTADO, String.class);
                if (resultado != null && SUCESSO.contains(resultado)) {
                    repositorio.marcarReprocessado(dl.id());
                    reprocessados++;
                    LOG.log(System.Logger.Level.INFO, "Dead letter {0} (eventId={1}) reprocessada: {2}",
                            dl.id(), dl.eventId(), resultado);
                    continue;
                }
                falhas++;
                StatusDeadLetter novo = registrarFalha(dl, troca);
                if (novo != StatusDeadLetter.INVALIDO) {
                    LOG.log(System.Logger.Level.INFO, "Ciclo de reprocessamento interrompido na dead letter {0}; "
                            + "as demais ficam para o próximo ciclo", dl.id());
                    break;
                }
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "Falha ao reenviar ou atualizar a dead letter " + dl.id()
                        + " (eventId=" + dl.eventId() + "): " + e, e);
                break;
            }
        }
        if (!pendentes.isEmpty()) {
            LOG.log(System.Logger.Level.INFO, "Reprocessamento: {0} pendente(s) lida(s), {1} reprocessada(s), {2} falha(s)",
                    pendentes.size(), reprocessados, falhas);
        }
        return new Resumo(true, reprocessados, falhas);
    }

    private Exchange reenviar(DeadLetter dl) {
        return produtor.request(EscutaRedis.DESTINO, troca -> {
            troca.getMessage().setBody(dl.evento());
            troca.getMessage().setHeader(EscutaRedis.HEADER_CANAL, dl.canal());
            troca.getMessage().setHeader(EncaminhadorDlq.HEADER_DLQ_ID, dl.id());
        });
    }

    private StatusDeadLetter registrarFalha(DeadLetter dl, Exchange troca) {
        Throwable erro = troca.getException() != null
                ? troca.getException() : troca.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);
        String descricao = erro == null
                ? "reprocesso terminou sem resultado (" + HEADER_RESULTADO + "="
                        + troca.getMessage().getHeader(HEADER_RESULTADO) + ")"
                : EncaminhadorDlq.descrever(erro);
        StatusDeadLetter novo;
        if (EncaminhadorDlq.invalido(erro)) {
            novo = StatusDeadLetter.INVALIDO;
        } else if (dl.reprocessos() + 1 >= limiteReprocesso) {
            novo = StatusDeadLetter.ABANDONADO;
        } else {
            novo = StatusDeadLetter.PENDENTE;
        }
        repositorio.registrarFalhaReprocesso(dl.id(), novo, descricao);
        System.Logger.Level nivel = novo == StatusDeadLetter.PENDENTE ? System.Logger.Level.INFO
                : System.Logger.Level.WARNING;
        String situacao = novo == StatusDeadLetter.PENDENTE ? "continua PENDENTE" : "passa a " + novo;
        LOG.log(nivel, "Reprocesso da dead letter {0} (eventId={1}) falhou; {2} (reprocessos={3}): {4}",
                dl.id(), dl.eventId(), situacao, dl.reprocessos() + 1, descricao);
        return novo;
    }

    /** Para o agendamento, espera o ciclo em andamento (até 10 s) e fecha o ProducerTemplate. Idempotente. */
    @Override
    public void close() {
        ScheduledExecutorService atual;
        synchronized (this) {
            if (fechado) {
                return;
            }
            fechado = true;
            atual = agendador;
        }
        if (atual != null) {
            atual.shutdown();
            try {
                if (!atual.awaitTermination(10, TimeUnit.SECONDS)) {
                    LOG.log(System.Logger.Level.WARNING, "Ciclo de reprocessamento não terminou a tempo; interrompendo");
                    atual.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                atual.shutdownNow();
            }
        }
        try {
            produtor.stop();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar o ProducerTemplate do reprocessador: " + e);
        }
    }
}
