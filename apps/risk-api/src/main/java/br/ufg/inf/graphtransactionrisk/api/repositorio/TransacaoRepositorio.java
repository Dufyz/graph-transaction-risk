package br.ufg.inf.graphtransactionrisk.api.repositorio;

import br.ufg.inf.graphtransactionrisk.api.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.api.modelo.Transacao;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.data.neo4j.repository.query.Query;
import org.springframework.data.repository.query.Param;

/** Acesso ao grafo para transaçãos (Spring Data Neo4j). */
public interface TransacaoRepositorio extends Neo4jRepository<Transacao, String> {

    /**
     * Busca pelo id do PostgreSQL.
     *
     * @param pgId id da linha no PostgreSQL
     * @return o nó, se existir
     */
    Optional<Transacao> findByPgId(Long pgId);

    // MATCH (e não MERGE): só grava em transação que já existe no grafo, sem criar nós soltos que o
    // integrador nunca sincronizaria (diagrama de sequência da avaliação, passo "gravar decisão").
    /**
     * Grava score, decisão e momento da avaliação na transação, se ela existir.
     *
     * @param txId     id da transação
     * @param score    score de 0 a 100
     * @param decision nome da decisão ({@code APROVAR}, {@code REVISAR} ou {@code BLOQUEAR})
     * @return o id da transação, ou vazio se ela não existe
     */
    @Query("""
            MATCH (t:Transaction {id: $txId})
            SET t.score = $score,
                t.decision = $decision,
                t.evaluatedAt = datetime()
            RETURN t.id""")
    Optional<String> gravarDecisao(@Param("txId") String txId, @Param("score") int score,
                                   @Param("decision") String decision);

    /**
     * Grava score e decisão; devolve o id da transação, ou vazio se ela não existe no grafo.
     *
     * @param txId    id da transação
     * @param score   score de 0 a 100
     * @param decisao decisão de risco
     * @return o id da transação, ou vazio se ela não existe
     */
    default Optional<String> gravarDecisao(String txId, int score, Decisao decisao) {
        return gravarDecisao(txId, score, decisao.name());
    }
}
