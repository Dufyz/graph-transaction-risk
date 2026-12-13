package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import java.util.Objects;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;

/**
 * Depois do commit no PostgreSQL, grava o {@code pgId} no nó da entidade criada pela API
 * ({@link EscritorNeo4j#gravarPgId}, docs/modelo-grafo.md 6.5).
 *
 * <p>Roda sempre que o {@link AplicadorEscritaNegocio} terminou e o {@code pg_id} é conhecido, também
 * quando o resultado foi {@code OBSOLETO}. Isso importa: se este passo falhar depois do commit, o
 * reenvio (retry ou reprocessamento da dead-letter) encontra o UUID já mapeado com
 * {@code last_occurred_at} igual ao do evento e termina {@code OBSOLETO}; se o {@code SET} dependesse
 * de {@code APLICADO}, o nó ficaria sem {@code pgId} para sempre. O comando é idempotente e barato.
 * {@code AccountDevice} (relacionamento) e exclusão de entidade nunca sincronizada não têm {@code pgId}.
 * {@code RiskDecision} não tem nó próprio (a transação já recebeu o seu {@code pgId} no
 * {@code transaction.created}): este passo nunca toca o Neo4j para ela, mesmo que o escritor devolva
 * um {@code pg_id}.
 */
final class CompletadorPgId implements Processor {

    private static final System.Logger LOG = System.getLogger(CompletadorPgId.class.getName());

    private final EscritorNeo4j escritor;

    CompletadorPgId(EscritorNeo4j escritor) {
        this.escritor = Objects.requireNonNull(escritor, "escritor");
    }

    @Override
    public void process(Exchange troca) {
        Long pgId = troca.getProperty(AplicadorEscritaNegocio.PROPRIEDADE_PG_ID, Long.class);
        EscritaNegocio escrita = troca.getMessage().getBody(EscritaNegocio.class);
        if (pgId == null || escrita.canonicalId() == null
                || EscritaNegocio.RISK_DECISION.equals(escrita.entityType())) {
            return;
        }
        escritor.gravarPgId(escrita.entityType(), escrita.canonicalId(), pgId);
        LOG.log(System.Logger.Level.DEBUG, "pgId={0} gravado no nó {1} {2}", pgId, escrita.entityType(),
                escrita.canonicalId());
    }
}
