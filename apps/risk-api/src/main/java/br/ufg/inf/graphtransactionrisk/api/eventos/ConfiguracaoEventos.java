package br.ufg.inf.graphtransactionrisk.api.eventos;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Publicador dos eventos da API em {@code spd.neo.events}; só conecta ao Redis na primeira publicação. */
@Configuration
public class ConfiguracaoEventos {

    /**
     * Publicador do canal {@code spd.neo.events}.
     *
     * @param uri endereço do Redis ({@code redis.uri})
     * @return o publicador
     */
    @Bean(destroyMethod = "close")
    PublicadorRedis publicadorEventos(@Value("${redis.uri:" + PublicadorRedis.URI_PADRAO + "}") String uri) {
        return new PublicadorRedis(uri, Canais.NEO_EVENTS);
    }
}
