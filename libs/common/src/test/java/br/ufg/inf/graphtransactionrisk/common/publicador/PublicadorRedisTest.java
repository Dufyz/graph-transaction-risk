package br.ufg.inf.graphtransactionrisk.common.publicador;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class PublicadorRedisTest {

    private static CrudOperation evento() {
        return CrudOperation.doDesktop("customer.created", "Customer", 7L,
                Map.of("name", "Maria", "document", "123"));
    }

    // Falhas de conexão (Redis indisponível) são testadas sem rede em PublicadorRedisMockTest; a entrega
    // a um assinante real, com Redis em container, em PublicadorRedisIntegracaoTest.

    @Test
    void construtor_rejeita_uri_ou_canal_nulos() {
        assertThrows(NullPointerException.class, () -> new PublicadorRedis(null, "spd.teste"));
        assertThrows(NullPointerException.class, () -> new PublicadorRedis("redis://localhost:6379", null));
    }

    /** A conexão é preguiçosa: criar e fechar não exige Redis no ar (o desktop sobe sem Redis). */
    @Test
    void deAmbiente_cria_o_publicador_sem_conectar() {
        PublicadorRedis publicador = PublicadorRedis.deAmbiente("spd.teste");

        assertNotNull(publicador);
        publicador.close();
    }

    /** Usa o construtor público (cliente Lettuce real), mas não chega a conectar. */
    @Test
    void publicador_fechado_nao_publica() {
        PublicadorRedis publicador = new PublicadorRedis("redis://localhost:1", "spd.teste");
        publicador.close();

        CompletableFuture<Long> futuro = publicador.publicar(evento());

        assertTrue(futuro.isCompletedExceptionally());
    }
}
