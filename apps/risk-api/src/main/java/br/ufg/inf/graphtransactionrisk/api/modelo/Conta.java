package br.ufg.inf.graphtransactionrisk.api.modelo;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;
import org.springframework.data.neo4j.core.schema.Relationship;

/** Conta (nó {@code Account} do grafo), com os dispositivos que usa. */
@Node("Account")
public class Conta {

    @Id
    private String id;

    private Long pgId;

    private String number;

    private StatusConta status;

    private Instant openedAt;

    @Relationship(type = "USES_DEVICE")
    private List<UsoDispositivo> dispositivos = new ArrayList<>();

    /** Construtor sem argumentos, exigido pelo Spring Data. */
    public Conta() { }

    /**
     * Cria a conta com o id informado.
     *
     * @param id id (UUID canônico)
     */
    public Conta(String id) {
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
     * Devolve o número da conta.
     *
     * @return o número da conta
     */
    public String getNumber() { return number; }
    /**
     * Define o número da conta.
     *
     * @param number o número da conta
     */
    public void setNumber(String number) { this.number = number; }
    /**
     * Devolve o status da conta.
     *
     * @return o status da conta
     */
    public StatusConta getStatus() { return status; }
    /**
     * Define o status da conta.
     *
     * @param status o status da conta
     */
    public void setStatus(StatusConta status) { this.status = status; }
    /**
     * Devolve a data de abertura.
     *
     * @return a data de abertura
     */
    public Instant getOpenedAt() { return openedAt; }
    /**
     * Define a data de abertura.
     *
     * @param openedAt a data de abertura
     */
    public void setOpenedAt(Instant openedAt) { this.openedAt = openedAt; }
    /**
     * Devolve os usos de dispositivo da conta (relacionamento USES_DEVICE).
     *
     * @return os usos de dispositivo da conta (relacionamento USES_DEVICE)
     */
    public List<UsoDispositivo> getDispositivos() { return dispositivos; }
}
