package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados;
import java.util.Objects;
import java.util.UUID;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/**
 * Entrada do receptor idempotente: primeiro passo de {@value RotaRoteamento#ID_PG_PARA_NEO} e de
 * {@value RotaRoteamento#ID_NEO_PARA_PG}, depois da validação do envelope e antes da tradução. Se o {@code eventId} já está em
 * {@code processed_event}, registra (INFO), põe {@value AplicadorEscrita#HEADER_RESULTADO} =
 * {@value #DUPLICADO} e encerra a troca com {@link Exchange#setRouteStop(boolean)}: nada é traduzido
 * nem gravado no destino, e a {@code onException} não é acionada.
 *
 * <p>O registro do evento é feito no fim da rota pelo {@link RegistradorProcessado}.
 */
final class VerificadorDuplicata implements Processor {

    static final String DUPLICADO = "DUPLICADO";

    private static final System.Logger LOG = System.getLogger(VerificadorDuplicata.class.getName());

    private final RepositorioEventosProcessados processados;

    VerificadorDuplicata(RepositorioEventosProcessados processados) {
        this.processados = Objects.requireNonNull(processados, "processados");
    }

    @Override
    public void process(Exchange troca) {
        UUID eventId = eventId(troca);
        if (processados.jaProcessado(eventId)) {
            troca.getMessage().setHeader(AplicadorEscrita.HEADER_RESULTADO, DUPLICADO);
            troca.setRouteStop(true);
            LOG.log(System.Logger.Level.INFO, "Evento {0} ({1}) duplicado: já processado, descartado sem escrever",
                    eventId, troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_TYPE));
        }
    }

    /**
     * O {@code eventId} do header que o {@link ValidadorEnvelope} preencheu, como UUID (a forma
     * textual não importa: maiúsculas e minúsculas dão o mesmo UUID).
     */
    static UUID eventId(Exchange troca) {
        Object valor = troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID);
        if (valor instanceof UUID uuid) {
            return uuid;
        }
        String json = troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON, String.class);
        if (valor == null) {
            throw new EventoInvalidoException("eventId ausente no header", json);
        }
        try {
            return UUID.fromString(valor.toString());
        } catch (IllegalArgumentException e) {
            throw new EventoInvalidoException("eventId " + valor + " não é um UUID", json, e);
        }
    }
}
