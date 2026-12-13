package br.ufg.inf.graphtransactionrisk.common.publicador;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Publica eventos {@link CrudOperation} em um canal Redis Pub/Sub, de forma assíncrona (Lettuce).
 *
 * <p>{@link #publicar} nunca bloqueia nem lança exceção de rede: o resultado vem em um
 * {@link CompletableFuture} e falhas são registradas em log (via {@link System.Logger}, que por
 * padrão escreve no console pelo java.util.logging). A conexão é aberta na primeira
 * publicação (quem cria o publicador sobe mesmo com o Redis fora do ar) e refeita na publicação
 * seguinte se a tentativa falhar. Com a conexão caída, os comandos são rejeitados em vez de
 * acumulados na memória. Redis Pub/Sub não guarda mensagens: evento publicado sem Redis disponível
 * se perde, e o log de falha é o único registro do ocorrido.
 *
 * <p>Pode ser usado por várias threads. Depois de {@link #close()}, {@link #publicar} devolve um
 * futuro que falha com {@link IllegalStateException}.
 */
public class PublicadorRedis implements AutoCloseable {

    /** Endereço usado por {@link #deAmbiente(String)} quando {@code REDIS_URI} não está definida. */
    public static final String URI_PADRAO = "redis://localhost:6379";

    private static final System.Logger LOG = System.getLogger(PublicadorRedis.class.getName());

    private final RedisClient cliente;
    private final RedisURI uri;
    private final String canal;

    // protegidos por "this"
    private CompletableFuture<StatefulRedisConnection<String, String>> conexao;
    private boolean fechado;

    /**
     * Cria o publicador sem conectar.
     *
     * @param redisUri endereço do Redis (ex.: {@code redis://localhost:6379})
     * @param canal    canal de publicação (ver {@code Canais})
     * @throws NullPointerException se algum argumento for nulo
     */
    public PublicadorRedis(String redisUri, String canal) {
        // valida os argumentos antes de criar o cliente, para não deixar um cliente aberto
        this(RedisURI.create(Objects.requireNonNull(redisUri, "redisUri")),
                Objects.requireNonNull(canal, "canal"));
    }

    private PublicadorRedis(RedisURI uri, String canal) {
        this(criarCliente(), uri, canal);
    }

    /** Recebe o cliente já criado; usado nos testes para injetar um cliente Lettuce mockado. */
    PublicadorRedis(RedisClient cliente, RedisURI uri, String canal) {
        this.cliente = Objects.requireNonNull(cliente, "cliente");
        this.uri = Objects.requireNonNull(uri, "uri");
        this.canal = Objects.requireNonNull(canal, "canal");
    }

    private static RedisClient criarCliente() {
        RedisClient cliente = RedisClient.create();
        cliente.setOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofSeconds(2)).build())
                .build());
        return cliente;
    }

    /**
     * Usa a variável de ambiente {@code REDIS_URI}, ou {@value #URI_PADRAO} se não existir. Só o
     * ambiente do processo é lido, não o arquivo {@code .env}.
     *
     * @param canal canal de publicação
     * @return publicador ainda não conectado
     */
    public static PublicadorRedis deAmbiente(String canal) {
        String uri = System.getenv("REDIS_URI");
        return new PublicadorRedis(uri == null || uri.isBlank() ? URI_PADRAO : uri, canal);
    }

    /**
     * Publica o evento sem bloquear.
     *
     * @param evento evento a publicar; {@code null} faz o futuro falhar com
     *               {@link NullPointerException}, sem conectar
     * @return futuro com o número de assinantes que receberam a mensagem; completa com
     *         exceção se a serialização ou a publicação falharem
     */
    public CompletableFuture<Long> publicar(CrudOperation evento) {
        final String json;
        try {
            json = JsonEventos.paraJson(Objects.requireNonNull(evento, "evento"));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Falha ao serializar o evento", e);
            return CompletableFuture.failedFuture(e);
        }

        return conexao()
                .thenCompose(c -> c.async().publish(canal, json))
                .whenComplete((assinantes, erro) -> {
                    if (erro != null) {
                        LOG.log(System.Logger.Level.WARNING,
                                "Falha ao publicar {0} (eventId={1}) em {2}: {3}",
                                evento.eventType(), evento.eventId(), canal, erro.toString());
                    } else {
                        LOG.log(System.Logger.Level.DEBUG,
                                "Publicado {0} (eventId={1}) em {2} para {3} assinante(s)",
                                evento.eventType(), evento.eventId(), canal, assinantes);
                    }
                });
    }

    private synchronized CompletableFuture<StatefulRedisConnection<String, String>> conexao() {
        if (fechado) {
            return CompletableFuture.failedFuture(new IllegalStateException("Publicador fechado"));
        }
        if (conexao == null) {
            CompletableFuture<StatefulRedisConnection<String, String>> nova =
                    cliente.connectAsync(StringCodec.UTF8, uri).toCompletableFuture();
            conexao = nova;
            // se a conexão falhar, a próxima publicação tenta de novo
            nova.whenComplete((c, erro) -> {
                if (erro != null) {
                    esquecer(nova);
                }
            });
            // retorna "nova" (e não o campo): se a falha foi imediata, o campo já foi zerado
            return nova;
        }
        return conexao;
    }

    private synchronized void esquecer(CompletableFuture<?> falha) {
        if (conexao == falha) {
            conexao = null;
        }
    }

    /**
     * Fecha a conexão (também a que ainda estiver sendo aberta) e desliga o cliente Lettuce, sem
     * esperar. Pode ser chamado mais de uma vez.
     */
    @Override
    public void close() {
        CompletableFuture<StatefulRedisConnection<String, String>> atual;
        synchronized (this) {
            fechado = true;
            atual = conexao;
            conexao = null;
        }
        if (atual != null) {
            atual.thenAccept(c -> c.closeAsync());
        }
        cliente.shutdownAsync();
    }
}