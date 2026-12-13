package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** {@link PublicadorDlqRedis} com o Lettuce simulado (Mockito), sem Redis. */
class PublicadorDlqRedisTest {

    private static final RedisURI URI = RedisURI.create("redis://localhost:6379");

    private final RedisClient cliente = mock(RedisClient.class);

    @SuppressWarnings("unchecked")
    private StatefulRedisConnection<String, String> conexao(boolean aberta) {
        StatefulRedisConnection<String, String> c = mock(StatefulRedisConnection.class);
        RedisCommands<String, String> comandos = mock(RedisCommands.class);
        when(c.isOpen()).thenReturn(aberta);
        when(c.sync()).thenReturn(comandos);
        when(comandos.publish(any(), any())).thenReturn(1L);
        return c;
    }

    @Test
    void conecta_na_primeira_publicacao_e_reaproveita_a_conexao() {
        StatefulRedisConnection<String, String> c = conexao(true);
        when(cliente.connect(StringCodec.UTF8, URI)).thenReturn(c);
        PublicadorDlqRedis publicador = new PublicadorDlqRedis(cliente, URI, Canais.DLQ);
        verify(cliente, never()).connect(StringCodec.UTF8, URI);

        publicador.publicar("{\"a\":1}");
        publicador.publicar("{\"a\":2}");

        verify(cliente, times(1)).connect(StringCodec.UTF8, URI);
        verify(c).setTimeout(Duration.ofMillis(PublicadorDlqRedis.TIMEOUT_MS));
        verify(c.sync()).publish(Canais.DLQ, "{\"a\":1}");
        verify(c.sync()).publish(Canais.DLQ, "{\"a\":2}");
    }

    @Test
    void reabre_a_conexao_que_caiu() {
        StatefulRedisConnection<String, String> caida = conexao(false);
        StatefulRedisConnection<String, String> nova = conexao(true);
        when(cliente.connect(StringCodec.UTF8, URI)).thenReturn(caida, nova);
        PublicadorDlqRedis publicador = new PublicadorDlqRedis(cliente, URI, Canais.DLQ);

        publicador.publicar("1");
        publicador.publicar("2");

        verify(caida).close();
        verify(nova.sync()).publish(Canais.DLQ, "2");
    }

    @Test
    void falha_de_conexao_e_propagada_e_a_proxima_publicacao_tenta_de_novo() {
        StatefulRedisConnection<String, String> c = conexao(true);
        when(cliente.connect(StringCodec.UTF8, URI))
                .thenThrow(new RedisConnectionException("recusada"))
                .thenReturn(c);
        PublicadorDlqRedis publicador = new PublicadorDlqRedis(cliente, URI, Canais.DLQ);

        assertThrows(RedisConnectionException.class, () -> publicador.publicar("1"));
        publicador.publicar("2");

        verify(c.sync()).publish(Canais.DLQ, "2");
    }

    @Test
    void close_fecha_conexao_e_cliente_e_e_idempotente() {
        StatefulRedisConnection<String, String> c = conexao(true);
        when(cliente.connect(StringCodec.UTF8, URI)).thenReturn(c);
        PublicadorDlqRedis publicador = new PublicadorDlqRedis(cliente, URI, Canais.DLQ);
        publicador.publicar("1");
        doThrow(new IllegalStateException("já fechada")).when(c).close();
        doThrow(new IllegalStateException("já encerrado")).when(cliente).shutdown();

        assertDoesNotThrow(publicador::close);
        publicador.close();

        verify(cliente, times(1)).shutdown();
        assertThrows(IllegalStateException.class, () -> publicador.publicar("2"));
    }

    @Test
    void close_sem_ter_conectado_so_encerra_o_cliente() {
        new PublicadorDlqRedis(cliente, URI, Canais.DLQ).close();
        verify(cliente).shutdown();
    }

    @Test
    void argumentos_obrigatorios() {
        assertThrows(NullPointerException.class, () -> new PublicadorDlqRedis(null, URI, Canais.DLQ));
        assertThrows(NullPointerException.class, () -> new PublicadorDlqRedis(cliente, null, Canais.DLQ));
        assertThrows(NullPointerException.class, () -> new PublicadorDlqRedis(cliente, URI, null));
        assertThrows(NullPointerException.class, () -> new PublicadorDlqRedis(cliente, URI, Canais.DLQ).publicar(null));
    }

    @Test
    void construtor_publico_nao_conecta() {
        PublicadorDlqRedis publicador = new PublicadorDlqRedis(RedisURI.create("redis://127.0.0.1:1"));
        assertThrows(RedisConnectionException.class, () -> publicador.publicar("1"));
        publicador.close();
    }
}
