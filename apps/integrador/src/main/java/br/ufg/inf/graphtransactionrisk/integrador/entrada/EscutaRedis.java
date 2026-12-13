package br.ufg.inf.graphtransactionrisk.integrador.entrada;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;

/**
 * Assina canais Redis Pub/Sub (Lettuce) e entrega cada mensagem, como texto bruto, à rota
 * Camel {@value #DESTINO}, com o nome do canal no header {@value #HEADER_CANAL}.
 *
 * <p>O corpo é o JSON exatamente como chegou: não há desserialização nem validação aqui (isso é
 * do receptor, na rota). Uma mensagem malformada ou uma falha na rota é registrada em log e
 * descartada, sem derrubar o listener.
 *
 * <p>Limitações e garantias:
 * <ul>
 *   <li>Redis Pub/Sub não guarda mensagens: evento publicado enquanto o integrador está fora do
 *       ar (ou desconectado) se perde.</li>
 *   <li>Se a conexão cair depois do {@link #start()}, o Lettuce reconecta e reassina os canais
 *       sozinho. Já a primeira conexão falha rápido: {@link #start()} lança exceção, sem
 *       tentar de novo.</li>
 *   <li>A ordem de chegada é preservada: as mensagens saem da thread de I/O do Lettuce (que não
 *       pode ser bloqueada) e são entregues ao Camel, uma por vez, por uma única thread. O retry
 *       da rota roda nessa thread e segura as mensagens seguintes enquanto espera.</li>
 *   <li>{@code spd.dlq} é recusado: o integrador publica nele, e assiná-lo criaria um laço.</li>
 * </ul>
 */
public class EscutaRedis implements AutoCloseable {

    /** Endpoint Camel que recebe as mensagens. */
    public static final String DESTINO = "direct:crud";

    /** Header com o canal Redis de origem da mensagem. */
    public static final String HEADER_CANAL = "canal";

    static final Duration TIMEOUT = Duration.ofSeconds(5);
    static final int LIMITE_LOG = 200;

    private static final System.Logger LOG = System.getLogger(EscutaRedis.class.getName());

    private final RedisClient cliente;
    private final ProducerTemplate produtor;
    private final RedisURI uri;
    private final List<String> canais;
    private final ExecutorService entregador;

    // protegidos por "this"
    private StatefulRedisPubSubConnection<String, String> conexao;
    private boolean iniciada;
    private boolean fechada;

    /**
     * Cria a escuta sem conectar; a conexão e a assinatura acontecem em {@link #start()}.
     *
     * @param uri    endereço do Redis
     * @param camel  contexto Camel onde está a rota {@value #DESTINO}
     * @param canais canais a assinar (pelo menos um)
     * @throws IllegalArgumentException se {@code canais} estiver vazio, tiver nome em branco ou
     *                                  incluir {@code spd.dlq}
     */
    public EscutaRedis(RedisURI uri, CamelContext camel, List<String> canais) {
        Objects.requireNonNull(camel, "camel");
        List<String> validados = validar(canais);
        ProducerTemplate produtor = camel.createProducerTemplate();
        this(criarCliente(), produtor, uri, validados);
    }

    /** Para testes: recebe o cliente Redis e o ProducerTemplate prontos (podem ser mocks). */
    EscutaRedis(RedisClient cliente, ProducerTemplate produtor, RedisURI uri, List<String> canais) {
        this.cliente = Objects.requireNonNull(cliente, "cliente");
        this.produtor = Objects.requireNonNull(produtor, "produtor");
        this.uri = Objects.requireNonNull(uri, "uri");
        this.canais = validar(canais);
        this.entregador = Executors.newSingleThreadExecutor(tarefa -> {
            Thread t = new Thread(tarefa, "escuta-redis-entrega");
            t.setDaemon(true);
            return t;
        });
    }

    private static RedisClient criarCliente() {
        RedisClient cliente = RedisClient.create();
        cliente.setOptions(ClientOptions.builder()
                .autoReconnect(true)
                .socketOptions(SocketOptions.builder().connectTimeout(TIMEOUT).build())
                .build());
        return cliente;
    }

    private static List<String> validar(List<String> canais) {
        Objects.requireNonNull(canais, "canais");
        if (canais.isEmpty() || canais.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw new IllegalArgumentException("Informe ao menos um canal, sem nomes vazios: " + canais);
        }
        if (canais.contains(Canais.DLQ)) {
            // o integrador publica em spd.dlq: assinar o próprio canal criaria um laço
            throw new IllegalArgumentException("A escuta não pode assinar " + Canais.DLQ + ": " + canais);
        }
        return List.copyOf(canais);
    }

    /**
     * Conecta ao Redis e assina os canais, esperando a confirmação por até 5 segundos.
     *
     * @throws IllegalStateException se a conexão ou a assinatura falharem (os recursos já abertos
     *                               são liberados e esta instância fica fechada), ou se já foi
     *                               iniciada ou fechada
     */
    public synchronized void start() {
        if (fechada) {
            throw new IllegalStateException("EscutaRedis já foi fechada");
        }
        if (iniciada) {
            throw new IllegalStateException("EscutaRedis já foi iniciada");
        }
        iniciada = true;
        try {
            conexao = cliente.connectPubSub(StringCodec.UTF8, uri);
            conexao.addListener(new Ouvinte());
            conexao.async().subscribe(canais.toArray(String[]::new))
                    .get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close();
            throw new IllegalStateException("Interrompido ao assinar " + canais + " em " + endereco(), e);
        } catch (Exception e) {
            close();
            throw new IllegalStateException(
                    "Falha ao conectar ou assinar " + canais + " no Redis em " + endereco() + ": " + e, e);
        }
        LOG.log(System.Logger.Level.INFO, "Assinando {0} em {1}; entregando em {2}", canais, endereco(), DESTINO);
    }

    /** Chamado pela thread de I/O do Lettuce: só agenda a entrega, nunca bloqueia nem lança. */
    void receber(String canal, String mensagem) {
        try {
            if (mensagem == null || mensagem.isBlank()) {
                LOG.log(System.Logger.Level.WARNING, "Mensagem nula ou em branco descartada (canal {0})", canal);
                return;
            }
            entregador.execute(() -> entregar(canal, mensagem));
        } catch (RejectedExecutionException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Mensagem do canal {0} descartada: listener encerrando. Início: {1}", canal, inicio(mensagem));
        }
    }

    private void entregar(String canal, String mensagem) {
        try {
            produtor.sendBodyAndHeader(DESTINO, mensagem, HEADER_CANAL, canal);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Falha ao entregar mensagem do canal {0} em {1}: {2}. Início: {3}",
                    canal, DESTINO, e, inicio(mensagem));
        }
    }

    /** Início do texto, para log: no máximo {@value #LIMITE_LOG} caracteres. */
    static String inicio(String texto) {
        if (texto == null) {
            return "null";
        }
        return texto.length() <= LIMITE_LOG ? texto : texto.substring(0, LIMITE_LOG) + "...";
    }

    private String endereco() {
        // host:porta, sem expor senha que esteja na URI
        return uri.getHost() + ":" + uri.getPort();
    }

    /**
     * Cancela a assinatura, fecha a conexão, espera as entregas pendentes (até 5 s), fecha o
     * ProducerTemplate e encerra o cliente Redis. Pode ser chamado mais de uma vez.
     */
    @Override
    public void close() {
        StatefulRedisPubSubConnection<String, String> atual;
        synchronized (this) {
            if (fechada) {
                return;
            }
            fechada = true;
            atual = conexao;
            conexao = null;
        }
        if (atual != null) {
            silenciosamente("cancelar a assinatura", () -> atual.async()
                    .unsubscribe(canais.toArray(String[]::new)).get(1, TimeUnit.SECONDS));
            silenciosamente("fechar a conexão", atual::close);
        }
        encerrarEntregador();
        silenciosamente("fechar o ProducerTemplate", produtor::stop);
        silenciosamente("encerrar o cliente Redis", cliente::shutdown);
    }

    private void encerrarEntregador() {
        entregador.shutdown();
        try {
            if (!entregador.awaitTermination(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.log(System.Logger.Level.WARNING, "Entregas pendentes descartadas no encerramento");
                entregador.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            entregador.shutdownNow();
        }
    }

    private static void silenciosamente(String descricao, Acao acao) {
        try {
            acao.executar();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.log(System.Logger.Level.DEBUG, "Interrompido ao " + descricao);
        } catch (Exception e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao " + descricao + ": " + e);
        }
    }

    @FunctionalInterface
    private interface Acao {
        void executar() throws Exception;
    }

    private final class Ouvinte extends RedisPubSubAdapter<String, String> {
        @Override
        public void message(String canal, String mensagem) {
            receber(canal, mensagem);
        }
    }
}
