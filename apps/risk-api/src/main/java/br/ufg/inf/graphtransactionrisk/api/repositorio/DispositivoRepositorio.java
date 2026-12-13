package br.ufg.inf.graphtransactionrisk.api.repositorio;

import br.ufg.inf.graphtransactionrisk.api.modelo.Dispositivo;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

/** Acesso ao grafo para dispositivos (Spring Data Neo4j). */
public interface DispositivoRepositorio extends Neo4jRepository<Dispositivo, String> {

    /**
     * Busca pelo id do PostgreSQL.
     *
     * @param pgId id da linha no PostgreSQL
     * @return o nó, se existir
     */
    Optional<Dispositivo> findByPgId(Long pgId);

    /**
     * Busca pela impressão digital.
     *
     * @param fingerprint impressão digital do dispositivo
     * @return o dispositivo, se existir
     */
    Optional<Dispositivo> findByFingerprint(String fingerprint);
}
