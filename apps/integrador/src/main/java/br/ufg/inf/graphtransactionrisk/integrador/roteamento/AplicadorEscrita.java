package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import java.util.Objects;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/**
 * Grava a {@link EscritaPlanejada} no Neo4j. Entidades com {@code pgId} passam pelo controle de
 * ordem do mapeador (regra 7 de docs/mapeamento-ids.md): evento mais antigo que o último aplicado é
 * descartado e registrado. O resultado fica no header {@value #HEADER_RESULTADO}.
 */
final class AplicadorEscrita implements Processor {

    static final String HEADER_RESULTADO = "resultado";

    private static final System.Logger LOG = System.getLogger(AplicadorEscrita.class.getName());

    private final MapeadorIds ids;
    private final EscritorNeo4j escritor;

    AplicadorEscrita(MapeadorIds ids, EscritorNeo4j escritor) {
        this.ids = Objects.requireNonNull(ids, "ids");
        this.escritor = Objects.requireNonNull(escritor, "escritor");
    }

    @Override
    public void process(Exchange troca) {
        EscritaPlanejada escrita = troca.getMessage().getBody(EscritaPlanejada.class);
        ResultadoAplicacao resultado;
        if (escrita.pgId() == null) {
            escritor.escrever(escrita.comandos());
            resultado = ResultadoAplicacao.APLICADO;
        } else {
            resultado = ids.aplicarSeMaisRecente(escrita.entityType(), escrita.pgId(), escrita.occurredAt(),
                    () -> escritor.escrever(escrita.comandos()));
        }
        troca.getMessage().setHeader(HEADER_RESULTADO, resultado.name());
        if (resultado == ResultadoAplicacao.OBSOLETO) {
            LOG.log(System.Logger.Level.INFO,
                    "Evento {0} ({1} {2} pgId={3}, occurredAt={4}) descartado: mais antigo que o último aplicado",
                    escrita.eventId(), escrita.eventType(), escrita.entityType(), escrita.pgId(), escrita.occurredAt());
        } else {
            LOG.log(System.Logger.Level.DEBUG, "Evento {0} ({1}) gravado no Neo4j", escrita.eventId(), escrita.eventType());
        }
    }
}
