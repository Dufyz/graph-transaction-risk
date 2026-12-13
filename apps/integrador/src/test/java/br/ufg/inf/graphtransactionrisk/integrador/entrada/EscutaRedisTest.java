package br.ufg.inf.graphtransactionrisk.integrador.entrada;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.pubsub.RedisPubSubListener;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.pubsub.api.async.RedisPubSubAsyncCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.apache.camel.ProducerTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EscutaRedisTest {

    private static final RedisURI URI = RedisURI.create("redis://localhost:6379");
    private static final String PG = "spd.pg.events";
    private static final String NEO = "spd.neo.events";

    @Mock
    private RedisClient cliente;
    @Mock
    private ProducerTemplate produtor;
    @Mock
    private StatefulRedisPubSubConnection<String, String> conexao;
    @Mock
    private RedisPubSubAsyncCommands<String, String> comandos;
    @Mock
    private RedisFuture<Void> assinatura;
    @Mock
    private RedisFuture<Void> cancelamento;

    private EscutaRedis escuta;

    @AfterEach
    void fechar() {
        if (escuta != null) {
            escuta.close();
        }
    }

    private void prepararConexao() {
        when(cliente.connectPubSub(StringCodec.UTF8, URI)).thenReturn(conexao);
        when(conexao.async()).thenReturn(comandos);
        when(comandos.subscribe(any(String[].class))).thenReturn(assinatura);
    }

    private RedisPubSubListener<String, String> iniciar() {
        prepararConexao();
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG, NEO));
        escuta.start();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<RedisPubSubListener<String, String>> ouvinte =
                ArgumentCaptor.forClass(RedisPubSubListener.class);
        verify(conexao).addListener(ouvinte.capture());
        return ouvinte.getValue();
    }

    @Test
    void start_assina_exatamente_os_canais_configurados() throws Exception {
        iniciar();

        verify(comandos).subscribe(PG, NEO);
        verify(assinatura).get(EscutaRedis.TIMEOUT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Test
    void mensagem_recebida_vira_envio_para_direct_crud_com_header_canal() {
        RedisPubSubListener<String, String> ouvinte = iniciar();

        ouvinte.message(PG, "{\"eventType\":\"account.created\"}");

        verify(produtor, timeout(2000))
                .sendBodyAndHeader("direct:crud", "{\"eventType\":\"account.created\"}", "canal", PG);
    }

    @Test
    void json_malformado_e_entregue_como_texto_bruto() {
        RedisPubSubListener<String, String> ouvinte = iniciar();

        ouvinte.message(NEO, "{isso nao e json");

        verify(produtor, timeout(2000)).sendBodyAndHeader("direct:crud", "{isso nao e json", "canal", NEO);
    }

    @Test
    void mensagem_nula_ou_em_branco_e_descartada_sem_chamar_o_camel() {
        RedisPubSubListener<String, String> ouvinte = iniciar();

        assertDoesNotThrow(() -> {
            ouvinte.message(PG, null);
            ouvinte.message(PG, "");
            ouvinte.message(PG, "   \n");
        });
        escuta.close(); // espera a fila de entrega esvaziar

        verify(produtor, never()).sendBodyAndHeader(anyString(), any(), anyString(), any());
    }

    @Test
    void excecao_do_camel_nao_escapa_nem_impede_a_mensagem_seguinte() {
        RedisPubSubListener<String, String> ouvinte = iniciar();
        doThrow(new IllegalStateException("rota quebrada"))
                .when(produtor).sendBodyAndHeader("direct:crud", "primeira", "canal", PG);

        assertDoesNotThrow(() -> ouvinte.message(PG, "primeira"));
        assertDoesNotThrow(() -> ouvinte.message(PG, "segunda"));

        verify(produtor, timeout(2000)).sendBodyAndHeader("direct:crud", "segunda", "canal", PG);
    }

    @Test
    void ordem_de_entrega_e_preservada() {
        RedisPubSubListener<String, String> ouvinte = iniciar();
        List<String> textos = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            textos.add("{\"n\":" + i + "}");
        }

        textos.forEach(t -> ouvinte.message(PG, t));
        escuta.close(); // espera as entregas pendentes

        InOrder ordem = inOrder(produtor);
        textos.forEach(t -> ordem.verify(produtor).sendBodyAndHeader("direct:crud", t, "canal", PG));
    }

    @Test
    void falha_na_conexao_vira_illegal_state_e_libera_recursos() {
        RedisConnectionException causa = new RedisConnectionException("conexão recusada");
        when(cliente.connectPubSub(StringCodec.UTF8, URI)).thenThrow(causa);
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG));

        IllegalStateException erro = assertThrows(IllegalStateException.class, escuta::start);

        assertSame(causa, erro.getCause());
        assertTrue(erro.getMessage().contains("localhost:6379"), erro.getMessage());
        verify(produtor).stop();
        verify(cliente).shutdown();
    }

    @Test
    void falha_na_assinatura_vira_illegal_state_e_libera_recursos() throws Exception {
        prepararConexao();
        when(assinatura.get(anyLong(), any()))
                .thenThrow(new ExecutionException(new RedisException("NOPERM")));
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG, NEO));

        IllegalStateException erro = assertThrows(IllegalStateException.class, escuta::start);

        assertTrue(erro.getMessage().contains("NOPERM"), erro.getMessage());
        verify(conexao).close();
        verify(produtor).stop();
        verify(cliente).shutdown();
    }

    @Test
    void assinatura_sem_resposta_no_prazo_vira_illegal_state() throws Exception {
        prepararConexao();
        when(assinatura.get(anyLong(), any())).thenThrow(new TimeoutException());
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG));

        assertThrows(IllegalStateException.class, escuta::start);
        verify(conexao).close();
        verify(cliente).shutdown();
    }

    @Test
    void interrupcao_durante_a_assinatura_vira_illegal_state_e_preserva_a_interrupcao() throws Exception {
        prepararConexao();
        when(assinatura.get(anyLong(), any())).thenThrow(new InterruptedException());
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG));

        try {
            assertThrows(IllegalStateException.class, escuta::start);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // limpa a marca para não afetar outros testes
        }
        verify(cliente).shutdown();
    }

    @Test
    void close_com_a_thread_interrompida_ainda_libera_tudo() throws Exception {
        iniciar();
        when(comandos.unsubscribe(any(String[].class))).thenReturn(cancelamento);
        when(cancelamento.get(anyLong(), any())).thenThrow(new InterruptedException());

        try {
            Thread.currentThread().interrupt();
            assertDoesNotThrow(escuta::close);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(conexao).close();
        verify(produtor).stop();
        verify(cliente).shutdown();
    }

    @Test
    void close_e_idempotente_e_fecha_conexao_cliente_e_produtor() throws Exception {
        iniciar();
        when(comandos.unsubscribe(any(String[].class))).thenReturn(cancelamento);

        escuta.close();
        escuta.close();

        verify(comandos).unsubscribe(PG, NEO);
        verify(cancelamento).get(1, java.util.concurrent.TimeUnit.SECONDS);
        verify(conexao, times(1)).close();
        verify(produtor, times(1)).stop();
        verify(cliente, times(1)).shutdown();
    }

    @Test
    void mensagem_apos_close_e_descartada_sem_excecao() {
        RedisPubSubListener<String, String> ouvinte = iniciar();
        escuta.close();

        assertDoesNotThrow(() -> ouvinte.message(PG, "{\"tarde\":true}"));
        verify(produtor, never()).sendBodyAndHeader(anyString(), any(), anyString(), any());
    }

    @Test
    void start_nao_pode_ser_chamado_duas_vezes_nem_depois_do_close() {
        iniciar();
        assertThrows(IllegalStateException.class, escuta::start);

        escuta.close();
        assertThrows(IllegalStateException.class, escuta::start);
    }

    @Test
    void close_sem_start_libera_recursos() {
        escuta = new EscutaRedis(cliente, produtor, URI, List.of(PG));

        escuta.close();

        verify(produtor).stop();
        verify(cliente).shutdown();
    }

    @Test
    void canais_vazios_ou_em_branco_sao_rejeitados() {
        assertThrows(IllegalArgumentException.class, () -> new EscutaRedis(cliente, produtor, URI, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new EscutaRedis(cliente, produtor, URI, List.of(" ")));
        assertThrows(NullPointerException.class, () -> new EscutaRedis(cliente, produtor, URI, null));
    }

    @Test
    void inicio_trunca_textos_longos_para_o_log() {
        assertEquals("null", EscutaRedis.inicio(null));
        assertEquals("curto", EscutaRedis.inicio("curto"));
        String longo = "x".repeat(500);
        assertEquals("x".repeat(EscutaRedis.LIMITE_LOG) + "...", EscutaRedis.inicio(longo));
    }

    @Test
    void recusa_assinar_o_canal_da_dlq_para_nao_criar_laco() {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new EscutaRedis(cliente, produtor, URI, List.of(PG, "spd.dlq")));
        assertTrue(erro.getMessage().contains("spd.dlq"), erro.getMessage());
    }
}
