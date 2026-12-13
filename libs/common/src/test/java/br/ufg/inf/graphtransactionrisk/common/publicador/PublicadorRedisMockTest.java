package br.ufg.inf.graphtransactionrisk.common.publicador;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import io.lettuce.core.ConnectionFuture;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.codec.StringCodec;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@link PublicadorRedis} com o cliente Lettuce mockado: sem rede e sem Redis. */
@ExtendWith(MockitoExtension.class)
class PublicadorRedisMockTest {

    private static final String CANAL = "spd.teste";
    private static final RedisURI URI = RedisURI.create("redis://localhost:6379");
    private static final long ESPERA_SEGUNDOS = 5;

    @Mock
    private RedisClient cliente;

    @Mock
    private StatefulRedisConnection<String, String> conexao;

    @Mock
    private RedisAsyncCommands<String, String> comandos;

    private PublicadorRedis publicador;

    @BeforeEach
    void criarPublicador() {
        publicador = new PublicadorRedis(cliente, URI, CANAL);
    }

    @AfterEach
    void fecharPublicador() {
        publicador.close();
    }

    private static CrudOperation evento() {
        return CrudOperation.doDesktop("customer.created", "Customer", 7L, Map.of("name", "Maria"));
    }

    /** Futuro de conexão como o Lettuce devolve, a partir de um {@link CompletableFuture}. */
    private static ConnectionFuture<StatefulRedisConnection<String, String>> futuroDeConexao(
            CompletableFuture<StatefulRedisConnection<String, String>> delegado) {
        return ConnectionFuture.from(InetSocketAddress.createUnresolved("localhost", 6379), delegado);
    }

    private ConnectionFuture<StatefulRedisConnection<String, String>> conexaoPronta() {
        return futuroDeConexao(CompletableFuture.completedFuture(conexao));
    }

    private static ConnectionFuture<StatefulRedisConnection<String, String>> conexaoFalha() {
        return futuroDeConexao(CompletableFuture.failedFuture(new RedisConnectionException("recusada")));
    }

    @SafeVarargs
    private void conectaCom(ConnectionFuture<StatefulRedisConnection<String, String>> primeira,
                            ConnectionFuture<StatefulRedisConnection<String, String>>... seguintes) {
        when(cliente.connectAsync(same(StringCodec.UTF8), eq(URI))).thenReturn(primeira, seguintes);
    }

    private void publishDevolve(RedisFuture<Long> resultado) {
        when(conexao.async()).thenReturn(comandos);
        when(comandos.publish(eq(CANAL), anyString())).thenReturn(resultado);
    }

    private static Throwable causaDaFalha(CompletableFuture<?> futuro) {
        ExecutionException erro = assertThrows(ExecutionException.class,
                () -> futuro.get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        return erro.getCause();
    }

    // ---- publicação -----------------------------------------------------------------------

    @Test
    void publica_o_json_do_evento_no_canal_e_devolve_o_numero_de_assinantes() throws Exception {
        conectaCom(conexaoPronta());
        publishDevolve(FuturoRedis.completo(3L));
        CrudOperation evento = evento();

        long assinantes = publicador.publicar(evento).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS);

        ArgumentCaptor<String> canal = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(comandos).publish(canal.capture(), json.capture());
        assertEquals(CANAL, canal.getValue());
        assertEquals(JsonEventos.paraJson(evento), json.getValue());
        assertEquals(3L, assinantes);
    }

    @Test
    void duas_publicacoes_seguidas_conectam_uma_unica_vez() throws Exception {
        conectaCom(conexaoPronta());
        publishDevolve(FuturoRedis.completo(1L));

        publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS);
        publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS);

        verify(cliente, times(1)).connectAsync(same(StringCodec.UTF8), eq(URI));
        verify(comandos, times(2)).publish(eq(CANAL), anyString());
    }

    @Test
    void publicacao_enquanto_conecta_aguarda_a_mesma_conexao() throws Exception {
        CompletableFuture<StatefulRedisConnection<String, String>> pendente = new CompletableFuture<>();
        conectaCom(futuroDeConexao(pendente));
        publishDevolve(FuturoRedis.completo(1L));

        CompletableFuture<Long> primeiro = publicador.publicar(evento());
        CompletableFuture<Long> segundo = publicador.publicar(evento());
        assertFalse(primeiro.isDone());

        pendente.complete(conexao);

        assertEquals(1L, primeiro.get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        assertEquals(1L, segundo.get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        verify(cliente, times(1)).connectAsync(same(StringCodec.UTF8), eq(URI));
    }

    // ---- falhas ---------------------------------------------------------------------------

    @Test
    void falha_na_conexao_falha_o_futuro_sem_lancar_e_a_proxima_publicacao_reconecta() throws Exception {
        CompletableFuture<StatefulRedisConnection<String, String>> tentativa = new CompletableFuture<>();
        conectaCom(futuroDeConexao(tentativa), conexaoPronta());
        publishDevolve(FuturoRedis.completo(1L));

        CompletableFuture<Long> primeiro = assertDoesNotThrow(() -> publicador.publicar(evento()));
        tentativa.completeExceptionally(new RedisConnectionException("recusada"));

        assertInstanceOf(RedisConnectionException.class, causaDaFalha(primeiro));

        assertEquals(1L, publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        verify(cliente, times(2)).connectAsync(same(StringCodec.UTF8), eq(URI));
    }

    @Test
    void falha_imediata_na_conexao_devolve_futuro_falho_sem_NullPointerException() throws Exception {
        // regressão: com o futuro já falho, o campo era zerado antes de ser devolvido
        conectaCom(conexaoFalha(), conexaoPronta());
        publishDevolve(FuturoRedis.completo(1L));

        CompletableFuture<Long> futuro = assertDoesNotThrow(() -> publicador.publicar(evento()));

        assertInstanceOf(RedisConnectionException.class, causaDaFalha(futuro));
        assertEquals(1L, publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        verify(cliente, times(2)).connectAsync(same(StringCodec.UTF8), eq(URI));
    }

    @Test
    void falha_no_publish_falha_o_futuro_sem_lancar_e_mantem_a_conexao() throws Exception {
        conectaCom(conexaoPronta());
        when(conexao.async()).thenReturn(comandos);
        when(comandos.publish(eq(CANAL), anyString()))
                .thenReturn(FuturoRedis.falho(new RedisException("Connection closed")))
                .thenReturn(FuturoRedis.completo(1L));

        CompletableFuture<Long> futuro = assertDoesNotThrow(() -> publicador.publicar(evento()));

        assertInstanceOf(RedisException.class, causaDaFalha(futuro));
        assertEquals(1L, publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
        verify(cliente, times(1)).connectAsync(same(StringCodec.UTF8), eq(URI));
    }

    @Test
    void publicar_null_devolve_futuro_falho_com_NullPointerException_e_nao_conecta() {
        CompletableFuture<Long> futuro = assertDoesNotThrow(() -> publicador.publicar(null));

        assertTrue(futuro.isCompletedExceptionally());
        assertInstanceOf(NullPointerException.class, causaDaFalha(futuro));
        verifyNoInteractions(cliente);
    }

    // ---- fechamento -----------------------------------------------------------------------

    @Test
    void close_fecha_a_conexao_e_o_cliente() throws Exception {
        conectaCom(conexaoPronta());
        publishDevolve(FuturoRedis.completo(1L));
        publicador.publicar(evento()).get(ESPERA_SEGUNDOS, TimeUnit.SECONDS);

        publicador.close();

        verify(conexao).closeAsync();
        verify(cliente).shutdownAsync();
    }

    @Test
    void close_sem_conexao_aberta_so_desliga_o_cliente() {
        publicador.close();

        verify(cliente).shutdownAsync();
        verify(cliente, never()).connectAsync(same(StringCodec.UTF8), eq(URI));
        verifyNoInteractions(conexao);
    }

    @Test
    void close_durante_a_conexao_fecha_a_conexao_quando_ela_completar() {
        CompletableFuture<StatefulRedisConnection<String, String>> pendente = new CompletableFuture<>();
        conectaCom(futuroDeConexao(pendente));
        publishDevolve(FuturoRedis.completo(0L));
        publicador.publicar(evento());

        publicador.close();
        verify(conexao, never()).closeAsync();
        pendente.complete(conexao);

        verify(conexao).closeAsync();
    }

    @Test
    void conexao_que_falha_depois_do_close_nao_e_refeita() {
        CompletableFuture<StatefulRedisConnection<String, String>> pendente = new CompletableFuture<>();
        conectaCom(futuroDeConexao(pendente));
        CompletableFuture<Long> futuro = publicador.publicar(evento());

        publicador.close();
        pendente.completeExceptionally(new RedisConnectionException("recusada"));

        assertInstanceOf(RedisConnectionException.class, causaDaFalha(futuro));
        assertInstanceOf(IllegalStateException.class, causaDaFalha(publicador.publicar(evento())));
        verify(cliente, times(1)).connectAsync(same(StringCodec.UTF8), eq(URI));
        verifyNoInteractions(conexao);
    }

    @Test
    void depois_de_fechado_publicar_falha_com_IllegalStateException_e_nao_conecta() {
        publicador.close();

        CompletableFuture<Long> futuro = assertDoesNotThrow(() -> publicador.publicar(evento()));

        assertInstanceOf(IllegalStateException.class, causaDaFalha(futuro));
        verify(cliente, never()).connectAsync(same(StringCodec.UTF8), eq(URI));
    }

    @Test
    void close_duas_vezes_nao_quebra() {
        publicador.close();

        assertDoesNotThrow(publicador::close);
    }

    // ---- concorrência ---------------------------------------------------------------------

    @Test
    void publicacoes_em_paralelo_abrem_uma_unica_conexao() throws Exception {
        int publicacoes = 20;
        CompletableFuture<StatefulRedisConnection<String, String>> pendente = new CompletableFuture<>();
        conectaCom(futuroDeConexao(pendente));
        publishDevolve(FuturoRedis.completo(1L));

        ExecutorService executor = Executors.newFixedThreadPool(publicacoes);
        try {
            CountDownLatch largada = new CountDownLatch(1);
            List<Future<CompletableFuture<Long>>> chamadas = new ArrayList<>();
            for (int i = 0; i < publicacoes; i++) {
                chamadas.add(executor.submit(() -> {
                    largada.await();
                    return publicador.publicar(evento());
                }));
            }
            largada.countDown();

            List<CompletableFuture<Long>> resultados = new ArrayList<>();
            for (Future<CompletableFuture<Long>> chamada : chamadas) {
                resultados.add(chamada.get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
            }
            pendente.complete(conexao);

            for (CompletableFuture<Long> resultado : resultados) {
                assertEquals(1L, resultado.get(ESPERA_SEGUNDOS, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }

        verify(cliente, times(1)).connectAsync(same(StringCodec.UTF8), eq(URI));
        verify(comandos, times(publicacoes)).publish(eq(CANAL), anyString());
    }

    // ---- construtor -----------------------------------------------------------------------

    @Test
    void construtor_de_teste_rejeita_argumentos_nulos() {
        assertThrows(NullPointerException.class, () -> new PublicadorRedis(null, URI, CANAL));
        assertThrows(NullPointerException.class, () -> new PublicadorRedis(cliente, null, CANAL));
        assertThrows(NullPointerException.class, () -> new PublicadorRedis(cliente, URI, null));
    }

    /** {@link RedisFuture} mínimo para devolver dos comandos mockados. */
    private static final class FuturoRedis<T> extends CompletableFuture<T> implements RedisFuture<T> {

        static <T> FuturoRedis<T> completo(T valor) {
            FuturoRedis<T> futuro = new FuturoRedis<>();
            futuro.complete(valor);
            return futuro;
        }

        static <T> FuturoRedis<T> falho(Throwable erro) {
            FuturoRedis<T> futuro = new FuturoRedis<>();
            futuro.completeExceptionally(erro);
            return futuro;
        }

        @Override
        public String getError() {
            return null;
        }

        @Override
        public boolean await(long timeout, TimeUnit unit) {
            return isDone();
        }
    }
}
