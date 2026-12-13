package br.ufg.inf.graphtransactionrisk.integrador.entrada;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.pubsub.RedisPubSubListener;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.pubsub.api.async.RedisPubSubAsyncCommands;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.apache.camel.CamelContext;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Camel de verdade, Redis simulado: as mensagens entram pelo listener do Lettuce (capturado do
 * mock da conexão) e seguem o mesmo caminho da produção até a rota.
 */
class EscutaRedisCamelTest {

    private static final RedisURI URI = RedisURI.create("redis://localhost:6379");
    private static final String PG = "spd.pg.events";
    private static final String NEO = "spd.neo.events";

    private final CamelContext camel = new DefaultCamelContext();
    private EscutaRedis escuta;

    @AfterEach
    void fechar() throws Exception {
        if (escuta != null) {
            escuta.close();
        }
        camel.close();
    }

    /** Liga uma EscutaRedis com Redis simulado e ProducerTemplate real; devolve o listener. */
    @SuppressWarnings("unchecked")
    private RedisPubSubListener<String, String> escutar() {
        RedisClient cliente = mock(RedisClient.class);
        StatefulRedisPubSubConnection<String, String> conexao = mock(StatefulRedisPubSubConnection.class);
        RedisPubSubAsyncCommands<String, String> comandos = mock(RedisPubSubAsyncCommands.class);
        when(cliente.connectPubSub(StringCodec.UTF8, URI)).thenReturn(conexao);
        when(conexao.async()).thenReturn(comandos);
        when(comandos.subscribe(any(String[].class))).thenReturn(mock(RedisFuture.class));

        escuta = new EscutaRedis(cliente, camel.createProducerTemplate(), URI, List.of(PG, NEO));
        escuta.start();

        ArgumentCaptor<RedisPubSubListener<String, String>> ouvinte =
                ArgumentCaptor.forClass(RedisPubSubListener.class);
        verify(conexao).addListener(ouvinte.capture());
        return ouvinte.getValue();
    }

    @Test
    void mensagens_chegam_na_rota_direct_crud_com_corpo_bruto_e_header_canal() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from(EscutaRedis.DESTINO).to("mock:crud");
            }
        });
        camel.start();
        MockEndpoint mock = camel.getEndpoint("mock:crud", MockEndpoint.class);
        mock.expectedBodiesReceived("{\"a\":1}", "{malformado", "{\"b\":2}");
        mock.message(0).header(EscutaRedis.HEADER_CANAL).isEqualTo(PG);
        mock.message(1).header(EscutaRedis.HEADER_CANAL).isEqualTo(PG);
        mock.message(2).header(EscutaRedis.HEADER_CANAL).isEqualTo(NEO);

        RedisPubSubListener<String, String> ouvinte = escutar();
        ouvinte.message(PG, "{\"a\":1}");
        ouvinte.message(PG, "{malformado");
        ouvinte.message(NEO, "{\"b\":2}");

        mock.assertIsSatisfied(5000);
        assertEquals(String.class, mock.getExchanges().get(0).getMessage().getBody().getClass());
    }

    @Test
    void rota_crud_entrada_existe_esta_iniciada_e_registra_o_canal_e_o_inicio_do_corpo_invalido() throws Exception {
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), mock(MapeadorIds.class), mock(EscritorNeo4j.class),
                mock(RepositorioEventosProcessados.class), FalhasParaTeste.SEM_ATRASO,
                new FalhasParaTeste().encaminhador()));
        camel.start();

        assertNotNull(camel.getRoute(RotaRoteamento.ID_ENTRADA));
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_ENTRADA).isStarted());

        Logger jul = Logger.getLogger(RotaRoteamento.class.getName());
        List<String> registros = new CopyOnWriteArrayList<>();
        CountDownLatch doisRegistros = new CountDownLatch(2);
        Handler captura = new Handler() {
            @Override
            public void publish(LogRecord r) {
                registros.add(java.text.MessageFormat.format(r.getMessage(), r.getParameters()));
                doisRegistros.countDown();
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        jul.addHandler(captura);
        try {
            RedisPubSubListener<String, String> ouvinte = escutar();
            ouvinte.message(PG, "{\"teste\":1}");
            ouvinte.message(NEO, "y".repeat(1000));

            assertTrue(doisRegistros.await(5, TimeUnit.SECONDS), "rota não registrou as mensagens: " + registros);
        } finally {
            jul.removeHandler(captura);
        }

        assertTrue(registros.get(0).contains(PG) && registros.get(0).contains("{\"teste\":1}"), registros.get(0));
        assertTrue(registros.get(1).contains(NEO), registros.get(1));
        assertTrue(registros.get(1).contains("y".repeat(EscutaRedis.LIMITE_LOG) + "..."), registros.get(1));
        assertTrue(!registros.get(1).contains("y".repeat(EscutaRedis.LIMITE_LOG + 1)), "corpo deveria estar truncado");
    }

    @Test
    void construtor_publico_falha_rapido_quando_o_redis_nao_responde() throws Exception {
        camel.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from(EscutaRedis.DESTINO).to("mock:crud");
            }
        });
        camel.start();
        // porta 1 em localhost: conexão recusada, sem depender de serviço externo
        escuta = new EscutaRedis(RedisURI.create("redis://127.0.0.1:1"), camel, List.of(PG));

        IllegalStateException erro = assertThrows(IllegalStateException.class, escuta::start);

        assertTrue(erro.getMessage().contains("127.0.0.1:1"), erro.getMessage());
    }

    @Test
    void construtor_publico_valida_os_argumentos() {
        assertThrows(NullPointerException.class, () -> new EscutaRedis(URI, null, List.of(PG)));
        assertThrows(IllegalArgumentException.class, () -> new EscutaRedis(URI, camel, List.of()));
    }
}
