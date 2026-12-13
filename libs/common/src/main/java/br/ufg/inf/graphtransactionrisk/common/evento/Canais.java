package br.ufg.inf.graphtransactionrisk.common.evento;

/**
 * Nomes dos canais Redis Pub/Sub do sistema (docs/esquema-eventos.md, seção "Canais").
 *
 * <p>Os nomes descrevem o contrato entre os módulos. O integrador já assina
 * {@link #PG_EVENTS} e {@link #NEO_EVENTS} e publica em {@link #DLQ}; o desktop e a risk-api ainda
 * não publicam nos seus canais.
 */
public final class Canais {

    /** Eventos do desktop (cadastros feitos no PostgreSQL); o integrador os grava no Neo4j. */
    public static final String PG_EVENTS = "spd.pg.events";

    /**
     * Eventos da API (cadastros e decisões de risco); o integrador os grava no PostgreSQL. As
     * decisões ({@code transaction.decided}); hoje a API só publica as decisões.
     */
    public static final String NEO_EVENTS = "spd.neo.events";

    /**
     * Eventos que falharam no integrador (inválidos ou com as tentativas esgotadas). Só o
     * integrador publica aqui; nenhum módulo assina este canal.
     */
    public static final String DLQ = "spd.dlq";

    private Canais() {
    }
}
