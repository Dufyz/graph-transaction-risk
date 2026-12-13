package br.ufg.inf.graphtransactionrisk.api.repositorio;

import br.ufg.inf.graphtransactionrisk.api.modelo.Cliente;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

/** Acesso ao grafo para clientes (Spring Data Neo4j). */
public interface ClienteRepositorio extends Neo4jRepository<Cliente, String> {

    /**
     * Busca pelo id do PostgreSQL.
     *
     * @param pgId id da linha no PostgreSQL
     * @return o nó, se existir
     */
    Optional<Cliente> findByPgId(Long pgId);

    /**
     * Busca pelo documento.
     *
     * @param document documento do cliente
     * @return o cliente, se existir
     */
    Optional<Cliente> findByDocument(String document);
}
