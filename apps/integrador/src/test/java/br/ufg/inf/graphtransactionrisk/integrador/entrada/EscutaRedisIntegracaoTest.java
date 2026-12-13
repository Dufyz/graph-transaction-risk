package br.ufg.inf.graphtransactionrisk.integrador.entrada;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.integrador.ServicosContainers;
import io.lettuce.core.RedisURI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Redis de verdade, em container ({@link ServicosContainers}). Evidência de que eventos publicados
 * chegam à rota. Sem Docker, o teste é ignorado.
 */
@Testcontainers(disabledWithoutDocker = true)
class EscutaRedisIntegracaoTest {

    @Test
    void eventos_publicados_nos_dois_canais_chegam_a_rota_camel() throws Exception {
        String uri = ServicosContainers.redisUri();
        CrudOperation doDesktop = CrudOperation.doDesktop("account.created", "account", 42L,
                Map.of("number", "IT-0001", "status", "ACTIVE"));
        CrudOperation daApi = CrudOperation.daApi("transaction.decided", "transaction",
                UUID.randomUUID().toString(), UUID.randomUUID(), Map.of("decision", "APPROVE"));

        try (CamelContext camel = new DefaultCamelContext()) {
            camel.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from(EscutaRedis.DESTINO).to("mock:crud");
                }
            });
            camel.start();
            MockEndpoint mock = camel.getEndpoint("mock:crud", MockEndpoint.class);
            mock.expectedMessageCount(2);

            try (EscutaRedis escuta = new EscutaRedis(RedisURI.create(uri), camel,
                         List.of(Canais.PG_EVENTS, Canais.NEO_EVENTS));
                 PublicadorRedis desktop = new PublicadorRedis(uri, Canais.PG_EVENTS);
                 PublicadorRedis api = new PublicadorRedis(uri, Canais.NEO_EVENTS)) {
                escuta.start();

                assertTrue(desktop.publicar(doDesktop).get(5, TimeUnit.SECONDS) >= 1);
                assertTrue(api.publicar(daApi).get(5, TimeUnit.SECONDS) >= 1);

                mock.assertIsSatisfied(5000);
            }

            // canais diferentes podem chegar em qualquer ordem entre si: compara por canal
            Map<String, String> porCanal = new HashMap<>();
            for (Exchange troca : mock.getExchanges()) {
                porCanal.put(troca.getMessage().getHeader(EscutaRedis.HEADER_CANAL, String.class),
                        troca.getMessage().getBody(String.class));
            }
            assertEquals(Map.of(
                    Canais.PG_EVENTS, JsonEventos.paraJson(doDesktop),
                    Canais.NEO_EVENTS, JsonEventos.paraJson(daApi)), porCanal);
        }
    }
}
