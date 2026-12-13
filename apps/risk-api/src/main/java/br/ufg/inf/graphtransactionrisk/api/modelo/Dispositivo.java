package br.ufg.inf.graphtransactionrisk.api.modelo;

import java.time.Instant;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/** Dispositivo (nó {@code Device} do grafo). */
@Node("Device")
public class Dispositivo {

    @Id
    private String id;

    private Long pgId;

    private String fingerprint;

    private String os;

    private Instant firstSeenAt;

    /** Construtor sem argumentos, exigido pelo Spring Data. */
    public Dispositivo() { }

    /**
     * Cria o dispositivo com o id informado.
     *
     * @param id id (UUID canônico)
     */
    public Dispositivo(String id) {
        this.id = id;
    }

    /**
     * Devolve o id (UUID canônico).
     *
     * @return o id (UUID canônico)
     */
    public String getId() { return id; }
    /**
     * Devolve o id da linha no PostgreSQL (nulo enquanto não sincronizado).
     *
     * @return o id da linha no PostgreSQL (nulo enquanto não sincronizado)
     */
    public Long getPgId() { return pgId; }
    /**
     * Define o id da linha no PostgreSQL (nulo enquanto não sincronizado).
     *
     * @param pgId o id da linha no PostgreSQL (nulo enquanto não sincronizado)
     */
    public void setPgId(Long pgId) { this.pgId = pgId; }
    /**
     * Devolve a impressão digital do dispositivo.
     *
     * @return a impressão digital do dispositivo
     */
    public String getFingerprint() { return fingerprint; }
    /**
     * Define a impressão digital do dispositivo.
     *
     * @param fingerprint a impressão digital do dispositivo
     */
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    /**
     * Devolve o sistema operacional.
     *
     * @return o sistema operacional
     */
    public String getOs() { return os; }
    /**
     * Define o sistema operacional.
     *
     * @param os o sistema operacional
     */
    public void setOs(String os) { this.os = os; }
    /**
     * Devolve a data do primeiro uso.
     *
     * @return a data do primeiro uso
     */
    public Instant getFirstSeenAt() { return firstSeenAt; }
    /**
     * Define a data do primeiro uso.
     *
     * @param firstSeenAt a data do primeiro uso
     */
    public void setFirstSeenAt(Instant firstSeenAt) { this.firstSeenAt = firstSeenAt; }
}
