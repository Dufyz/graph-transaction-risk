package br.ufg.inf.graphtransactionrisk.api.risco;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Component;

/** Implementação das consultas do motor de risco sobre o Neo4j (docs/modelo-grafo.md, seção 7.4). */
@Component
public class ConsultasGrafoNeo4j implements ConsultasGrafo {

    private final Neo4jClient neo4j;

    /**
     * Cria as consultas.
     *
     * @param neo4j cliente do Neo4j
     */
    public ConsultasGrafoNeo4j(Neo4jClient neo4j) {
        this.neo4j = neo4j;
    }

    @Override
    public long transacoesEnviadas(String contaId, Instant desde, Instant ate) {
        return neo4j.query("""
                        MATCH (:Account {id: $contaId})-[:SENT]->(t:Transaction)
                        WHERE t.timestamp >= datetime($desde) AND t.timestamp < datetime($ate)
                        RETURN count(t) AS qtd""")
                .bind(contaId).to("contaId")
                .bind(desde.toString()).to("desde")
                .bind(ate.toString()).to("ate")
                .fetchAs(Long.class)
                .one()
                .orElse(0L);
    }

    @Override
    public Optional<Instant> primeiroUsoDispositivo(String contaId, String dispositivoId) {
        return neo4j.query("""
                        MATCH (:Account {id: $contaId})-[u:USES_DEVICE]->(:Device {id: $dispositivoId})
                        WHERE u.firstSeen IS NOT NULL
                        RETURN u.firstSeen AS primeiroUso""")
                .bind(contaId).to("contaId")
                .bind(dispositivoId).to("dispositivoId")
                .fetchAs(Instant.class)
                .mappedBy((tipos, registro) -> registro.get("primeiroUso").asZonedDateTime().toInstant())
                .one();
    }

    @Override
    public long outrasContasNoDispositivo(String contaId, String dispositivoId) {
        return neo4j.query("""
                        MATCH (:Account {id: $contaId})-[:USES_DEVICE]->(:Device {id: $dispositivoId})
                              <-[:USES_DEVICE]-(o:Account)
                        WHERE o.id <> $contaId
                        RETURN count(DISTINCT o) AS outrasContas""")
                .bind(contaId).to("contaId")
                .bind(dispositivoId).to("dispositivoId")
                .fetchAs(Long.class)
                .one()
                .orElse(0L);
    }

    @Override
    public boolean existeCaminho(String contaInicialId, String contaFinalId, Instant desde,
            int minTransferencias, int maxTransferencias) {
        if (minTransferencias < 1 || maxTransferencias < minTransferencias) {
            throw new IllegalArgumentException("limites de transferências inválidos");
        }
        String consulta = """
                RETURN EXISTS {
                    MATCH (:Account {id: $inicio})
                          ( (:Account)-[:SENT]->(t:Transaction WHERE t.timestamp >= datetime($desde))
                            -[:RECEIVED_BY]->(:Account) ){%d,%d}
                          (:Account {id: $fim})
                } AS existe""".formatted(minTransferencias, maxTransferencias);
        return neo4j.query(consulta)
                .bind(contaInicialId).to("inicio")
                .bind(contaFinalId).to("fim")
                .bind(desde.toString()).to("desde")
                .fetchAs(Boolean.class)
                .one()
                .orElse(false);
    }
}
