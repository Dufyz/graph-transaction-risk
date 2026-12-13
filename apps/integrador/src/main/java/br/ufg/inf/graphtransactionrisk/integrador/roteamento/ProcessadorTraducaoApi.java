package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApi;
import java.util.Objects;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/** Aplica um {@link TradutorApi}: corpo {@link CrudOperation} → corpo {@link EscritaNegocio}. */
final class ProcessadorTraducaoApi<T> implements Processor {

    private final TradutorApi<T> tradutor;

    ProcessadorTraducaoApi(TradutorApi<T> tradutor) {
        this.tradutor = Objects.requireNonNull(tradutor, "tradutor");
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
            troca.getMessage().setBody(tradutor.traduzir(evento));
        } catch (DadoInvalidoException e) {
            throw new EventoInvalidoException(e.getMessage(), json, e);
        }
    }
}
