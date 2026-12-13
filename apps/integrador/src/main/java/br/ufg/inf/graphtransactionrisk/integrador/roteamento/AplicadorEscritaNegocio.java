package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import java.util.Objects;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/**
 * Grava a {@link EscritaNegocio} no PostgreSQL pelo {@link EscritorNegocio} (regras de
 * docs/sincronizacao-api-postgres.md). O resultado ({@code APLICADO} ou {@code OBSOLETO}) vai para
 * o header {@value AplicadorEscrita#HEADER_RESULTADO} e o {@code pg_id} da entidade, quando
 * conhecido, para a propriedade {@value #PROPRIEDADE_PG_ID}, usada pelo {@link CompletadorPgId}. O
 * corpo continua sendo a {@code EscritaNegocio}.
 *
 * <p>Exceções do escritor sobem para a {@code onException} da rota (retry e dead-letter), exceto
 * {@link DadoInvalidoException}, que vira {@link EventoInvalidoException} (sem retry).
 */
final class AplicadorEscritaNegocio implements Processor {

    static final String PROPRIEDADE_PG_ID = "pgIdNegocio";

    private static final System.Logger LOG = System.getLogger(AplicadorEscritaNegocio.class.getName());

    private final EscritorNegocio escritor;

    AplicadorEscritaNegocio(EscritorNegocio escritor) {
        this.escritor = Objects.requireNonNull(escritor, "escritor");
    }

    @Override
    public void process(Exchange troca) {
        EscritaNegocio escrita = troca.getMessage().getBody(EscritaNegocio.class);
        EscritorNegocio.Resultado resultado;
        try {
            resultado = escritor.aplicar(escrita);
        } catch (DadoInvalidoException e) {
            throw new EventoInvalidoException(e.getMessage(),
                    troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON, String.class), e);
        }
        troca.getMessage().setHeader(AplicadorEscrita.HEADER_RESULTADO, resultado.resultado().name());
        troca.setProperty(PROPRIEDADE_PG_ID, resultado.pgId());
        Object eventId = troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID);
        Object eventType = troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_TYPE);
        if (resultado.resultado() == ResultadoAplicacao.OBSOLETO) {
            LOG.log(System.Logger.Level.INFO,
                    "Evento {0} ({1} {2} {3}, occurredAt={4}) descartado: mais antigo que o último aplicado, "
                            + "duplicata lógica ou nada a excluir",
                    eventId, eventType, escrita.entityType(), escrita.canonicalId(), escrita.occurredAt());
        } else {
            LOG.log(System.Logger.Level.DEBUG, "Evento {0} ({1}) gravado no PostgreSQL (pg_id={2})",
                    eventId, eventType, resultado.pgId());
        }
    }
}
