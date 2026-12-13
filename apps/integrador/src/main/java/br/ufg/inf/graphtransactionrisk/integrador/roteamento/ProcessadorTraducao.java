package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Traducao;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutor;
import java.util.Objects;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/** Aplica um {@link Tradutor}: corpo {@link CrudOperation} → corpo {@link EscritaPlanejada}. */
final class ProcessadorTraducao<T> implements Processor {

    private final Tradutor<T> tradutor;
    private final MapeadorIds ids;

    ProcessadorTraducao(Tradutor<T> tradutor, MapeadorIds ids) {
        this.tradutor = Objects.requireNonNull(tradutor, "tradutor");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    @Override
    public void process(Exchange troca) {
        CrudOperation evento = troca.getMessage().getBody(CrudOperation.class);
        String json = troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON, String.class);
        if (!tradutor.eventTypes().contains(evento.eventType())) {
            throw new EventoInvalidoException("eventType " + evento.eventType() + " desconhecido para "
                    + tradutor.entityType() + " (aceitos: " + tradutor.eventTypes() + ")", json);
        }
        try {
            Traducao<T> traducao = tradutor.paraCanonico(evento, ids);
            troca.getMessage().setBody(new EscritaPlanejada(evento.eventId(), evento.eventType(),
                    traducao.entityType(), traducao.pgId(), evento.occurredAt(), tradutor.paraNeo4j(traducao)));
        } catch (DadoInvalidoException e) {
            throw new EventoInvalidoException(e.getMessage(), json, e);
        }
    }
}
