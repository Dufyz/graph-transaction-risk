package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import java.util.Objects;

/**
 * {@link PublicadorDlq} com Lettuce, publicando em {@value Canais#DLQ}.
 *
 * <p>Usa uma conexão <em>de publicação</em> própria, separada da conexão da {@code EscutaRedis}:
 * uma conexão em modo subscribe não aceita {@code PUBLISH}. A conexão é aberta na primeira
 * publicação (o integrador sobe mesmo sem publicar nada na DLQ) e reaberta na seguinte se tiver
 * caído. Cada publicação espera no máximo {@value #TIMEOUT_MS} ms; com a conexão caída os comandos
 * são rejeitados na hora, em vez de acumulados.
 */
public final class PublicadorDlqRedis implements PublicadorDlq, AutoCloseable {

    static final long TIMEOUT_MS = 2_000;

    private static final System.Logger LOG = System.getLogger(PublicadorDlqRedis.class.getName());

    private final RedisClient cliente;
    private final RedisURI uri;
    private final String canal;

    // protegidos por "this"
    private StatefulRedisConnection<String, String> conexao;
    private boolean fechado;

    /**
     * Publicador ainda sem conexão; a primeira é aberta na primeira publicação.
     *
     * @param uri endereço do Redis
     */
    public PublicadorDlqRedis(RedisURI uri) {
        this(criarCliente(), uri, Canais.DLQ);
    }

    /** Para testes: recebe o cliente Lettuce pronto (pode ser mock). */
    PublicadorDlqRedis(RedisClient cliente, RedisURI uri, String canal) {
        this.cliente = Objects.requireNonNull(cliente, "cliente");
        this.uri = Objects.requireNonNull(uri, "uri");
        this.canal = Objects.requireNonNull(canal, "canal");
    }

    private static RedisClient criarCliente() {
        RedisClient cliente = RedisClient.create();
        cliente.setOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(TIMEOUT_MS)).build())
                .build());
        return cliente;
    }

    @Override
    public synchronized void publicar(String envelopeJson) {
        Objects.requireNonNull(envelopeJson, "envelopeJson");
        if (fechado) {
            throw new IllegalStateException("Publicador da DLQ já foi fechado");
        }
        if (conexao == null || !conexao.isOpen()) {
            fecharConexao();
            StatefulRedisConnection<String, String> nova = cliente.connect(StringCodec.UTF8, uri);
            nova.setTimeout(Duration.ofMillis(TIMEOUT_MS));
            conexao = nova;
        }
        Long assinantes = conexao.sync().publish(canal, envelopeJson);
        LOG.log(System.Logger.Level.DEBUG, "Envelope publicado em {0} para {1} assinante(s)", canal, assinantes);
    }

    /** Fecha a conexão e encerra o cliente. Idempotente. */
    @Override
    public synchronized void close() {
        if (fechado) {
            return;
        }
        fechado = true;
        fecharConexao();
        try {
            cliente.shutdown();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao encerrar o cliente Redis da DLQ: " + e);
        }
    }

    private void fecharConexao() {
        if (conexao == null) {
            return;
        }
        try {
            conexao.close();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar a conexão de publicação da DLQ: " + e);
        }
        conexao = null;
    }
}
