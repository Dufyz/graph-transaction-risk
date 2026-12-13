package br.ufg.inf.graphtransactionrisk.api.repositorio;

import br.ufg.inf.graphtransactionrisk.api.modelo.Conta;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

/** Acesso ao grafo para contas (Spring Data Neo4j). */
public interface ContaRepositorio extends Neo4jRepository<Conta, String> {

    /**
     * Busca pelo id do PostgreSQL.
     *
     * @param pgId id da linha no PostgreSQL
     * @return o nó, se existir
     */
    Optional<Conta> findByPgId(Long pgId);

    /**
     * Busca pelo número da conta.
     *
     * @param number número da conta
     * @return a conta, se existir
     */
    Optional<Conta> findByNumber(String number);
}
