package br.ufg.inf.graphtransactionrisk.api.modelo;

import java.time.Instant;
import org.springframework.data.neo4j.core.schema.RelationshipId;
import org.springframework.data.neo4j.core.schema.RelationshipProperties;
import org.springframework.data.neo4j.core.schema.TargetNode;

/** Uso de um dispositivo por uma conta (propriedades do relacionamento {@code USES_DEVICE}). */
@RelationshipProperties
public class UsoDispositivo {

    @RelationshipId
    private String id;

    @TargetNode
    private Dispositivo dispositivo;

    private Instant firstSeen;

    private Instant lastSeen;

    /** Construtor sem argumentos, exigido pelo Spring Data. */
    public UsoDispositivo() { }

    /**
     * Cria o uso de um dispositivo.
     *
     * @param dispositivo dispositivo usado
     * @param firstSeen   primeiro uso
     * @param lastSeen    último uso
     */
    public UsoDispositivo(Dispositivo dispositivo, Instant firstSeen, Instant lastSeen) {
        this.dispositivo = dispositivo;
        this.firstSeen = firstSeen;
        this.lastSeen = lastSeen;
    }

    /**
     * Devolve o id (UUID canônico).
     *
     * @return o id (UUID canônico)
     */
    public String getId() { return id; }
    /**
     * Devolve o dispositivo (nó de destino do relacionamento).
     *
     * @return o dispositivo (nó de destino do relacionamento)
     */
    public Dispositivo getDispositivo() { return dispositivo; }
    /**
     * Define o dispositivo (nó de destino do relacionamento).
     *
     * @param dispositivo o dispositivo (nó de destino do relacionamento)
     */
    public void setDispositivo(Dispositivo dispositivo) { this.dispositivo = dispositivo; }
    /**
     * Devolve o primeiro uso do dispositivo pela conta.
     *
     * @return o primeiro uso do dispositivo pela conta
     */
    public Instant getFirstSeen() { return firstSeen; }
    /**
     * Define o primeiro uso do dispositivo pela conta.
     *
     * @param firstSeen o primeiro uso do dispositivo pela conta
     */
    public void setFirstSeen(Instant firstSeen) { this.firstSeen = firstSeen; }
    /**
     * Devolve o último uso do dispositivo pela conta.
     *
     * @return o último uso do dispositivo pela conta
     */
    public Instant getLastSeen() { return lastSeen; }
    /**
     * Define o último uso do dispositivo pela conta.
     *
     * @param lastSeen o último uso do dispositivo pela conta
     */
    public void setLastSeen(Instant lastSeen) { this.lastSeen = lastSeen; }
}
