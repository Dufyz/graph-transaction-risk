package br.ufg.inf.graphtransactionrisk.desktop.infra;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.EventoCrud;
import br.ufg.inf.graphtransactionrisk.desktop.repositorio.PublicadorEventos;

/**
 * Publica no canal {@code spd.pg.events} do Redis os eventos gerados pelo desktop, usando o {@link br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis} do módulo {@code common}.
 *
 * <p>A publicação não bloqueia a tela e falhas de rede só são registradas em log: se o Redis estiver fora do ar, o evento se perde.
 */
public class PublicadorEventosRedis implements PublicadorEventos, AutoCloseable {

    private final PublicadorRedis redis;

    /**
     * Cria o publicador. A conexão só é aberta na primeira publicação.
     *
     * @param uri URI do Redis
     */
    public PublicadorEventosRedis(String uri) {
        this.redis = new PublicadorRedis(uri, Canais.PG_EVENTS);
    }

    /**
     * Converte o evento para o envelope do {@code common} e o publica.
     *
     * @param evento evento gerado pelo repositório ou pelos serviços
     */
    @Override
    public void publicar(EventoCrud evento) {
        redis.publicar(envelope(evento));
    }

    /**
     * Monta o envelope do evento, preservando o {@code eventId} e o momento já gerados. O {@code pgId} fica ausente quando o evento não tem ID próprio (vínculo conta-dispositivo).
     *
     * @param evento evento do desktop
     * @return envelope com {@code source} igual a {@code desktop}
     */
    static CrudOperation envelope(EventoCrud evento) {
        Number pgId = evento.pgId() instanceof Number numero ? numero : null;
        return CrudOperation.doDesktop(evento.eventId(), evento.occurredAt(), evento.tipoEvento(),
                evento.entidade(), pgId, evento.dados());
    }

    /**
     * Fecha a conexão com o Redis.
     */
    @Override
    public void close() {
        redis.close();
    }
}
