package br.ufg.inf.graphtransactionrisk.api.modelo;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;
import org.springframework.data.neo4j.core.schema.Relationship;

/** Cliente (nó {@code Customer} do grafo). O cadastro vem do PostgreSQL pelo integrador; a API só lê. */
@Node("Customer")
public class Cliente {

    @Id
    private String id;

    private Long pgId;

    private String name;

    private String document;

    private Instant createdAt;

    @Relationship(type = "OWNS")
    private List<Conta> contas = new ArrayList<>();

    /** Construtor sem argumentos, exigido pelo Spring Data. */
    public Cliente() { }

    /**
     * Cria o cliente com o id informado.
     *
     * @param id id (UUID canônico)
     */
    public Cliente(String id) {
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
     * Devolve o nome.
     *
     * @return o nome
     */
    public String getName() { return name; }
    /**
     * Define o nome.
     *
     * @param name o nome
     */
    public void setName(String name) { this.name = name; }
    /**
     * Devolve o documento.
     *
     * @return o documento
     */
    public String getDocument() { return document; }
    /**
     * Define o documento.
     *
     * @param document o documento
     */
    public void setDocument(String document) { this.document = document; }
    /**
     * Devolve a data de criação.
     *
     * @return a data de criação
     */
    public Instant getCreatedAt() { return createdAt; }
    /**
     * Define a data de criação.
     *
     * @param createdAt a data de criação
     */
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    /**
     * Devolve as contas do cliente (relacionamento OWNS).
     *
     * @return as contas do cliente (relacionamento OWNS)
     */
    public List<Conta> getContas() { return contas; }
}
