package br.ufg.inf.graphtransactionrisk.common.publicador;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Redis de verdade, em container (mesma imagem do {@code docker-compose.yml}): o evento publicado
 * chega intacto a um assinante do canal. Sem Docker, o teste é ignorado.
 */
@Testcontainers(disabledWithoutDocker = true)
class PublicadorRedisIntegracaoTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Test
    void entrega_o_evento_ao_assinante_do_canal() throws Exception {
        String uri = "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
        String canal = "spd.teste." + UUID.randomUUID();
        CompletableFuture<String> recebida = new CompletableFuture<>();

        RedisClient assinante = RedisClient.create();
        try (StatefulRedisPubSubConnection<String, String> conexao = assinante.connectPubSub(RedisURI.create(uri));
             PublicadorRedis publicador = new PublicadorRedis(uri, canal)) {
            conexao.addListener(new RedisPubSubAdapter<>() {
                @Override
                public void message(String c, String mensagem) {
                    recebida.complete(mensagem);
                }
            });
            conexao.sync().subscribe(canal);

            CrudOperation enviado = CrudOperation.doDesktop("customer.created", "Customer", 7L,
                    Map.of("name", "Maria", "document", "123"));
            long assinantes = publicador.publicar(enviado).get(10, TimeUnit.SECONDS);

            assertEquals(1L, assinantes);
            assertEquals(enviado, JsonEventos.deJson(recebida.get(10, TimeUnit.SECONDS)));
        } finally {
            assinante.shutdown();
        }
    }
}
