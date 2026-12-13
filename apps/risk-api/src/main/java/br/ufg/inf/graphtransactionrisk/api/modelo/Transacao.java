package br.ufg.inf.graphtransactionrisk.api.modelo;

import java.time.Instant;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;
import org.springframework.data.neo4j.core.schema.Relationship;

/** Transação (nó {@code Transaction} do grafo), com a decisão de risco gravada pela avaliação. */
@Node("Transaction")
public class Transacao {

    @Id
    private String id;

    private Long pgId;

    private Double amount;

    private String currency;

    private Instant timestamp;

    private String channel;

    private Integer score;

    private Decisao decision;

    private Instant evaluatedAt;

    @Relationship(type = "SENT", direction = Relationship.Direction.INCOMING)
    private Conta origem;

    @Relationship(type = "RECEIVED_BY")
    private Conta destino;

    /** Construtor sem argumentos, exigido pelo Spring Data. */
    public Transacao() { }

    /**
     * Cria a transação com o id informado.
     *
     * @param id id (UUID canônico)
     */
    public Transacao(String id) {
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
     * Devolve o valor.
     *
     * @return o valor
     */
    public Double getAmount() { return amount; }
    /**
     * Define o valor.
     *
     * @param amount o valor
     */
    public void setAmount(Double amount) { this.amount = amount; }
    /**
     * Devolve a moeda.
     *
     * @return a moeda
     */
    public String getCurrency() { return currency; }
    /**
     * Define a moeda.
     *
     * @param currency a moeda
     */
    public void setCurrency(String currency) { this.currency = currency; }
    /**
     * Devolve o momento da transação.
     *
     * @return o momento da transação
     */
    public Instant getTimestamp() { return timestamp; }
    /**
     * Define o momento da transação.
     *
     * @param timestamp o momento da transação
     */
    public void setTimestamp(Instant timestamp) { this.timestamp = timestamp; }
    /**
     * Devolve o canal.
     *
     * @return o canal
     */
    public String getChannel() { return channel; }
    /**
     * Define o canal.
     *
     * @param channel o canal
     */
    public void setChannel(String channel) { this.channel = channel; }
    /**
     * Devolve o score de risco (0 a 100), nulo se ainda não avaliada.
     *
     * @return o score de risco (0 a 100), nulo se ainda não avaliada
     */
    public Integer getScore() { return score; }
    /**
     * Define o score de risco (0 a 100), nulo se ainda não avaliada.
     *
     * @param score o score de risco (0 a 100), nulo se ainda não avaliada
     */
    public void setScore(Integer score) { this.score = score; }
    /**
     * Devolve a decisão de risco, nula se ainda não avaliada.
     *
     * @return a decisão de risco, nula se ainda não avaliada
     */
    public Decisao getDecision() { return decision; }
    /**
     * Define a decisão de risco, nula se ainda não avaliada.
     *
     * @param decision a decisão de risco, nula se ainda não avaliada
     */
    public void setDecision(Decisao decision) { this.decision = decision; }
    /**
     * Devolve o momento da avaliação.
     *
     * @return o momento da avaliação
     */
    public Instant getEvaluatedAt() { return evaluatedAt; }
    /**
     * Define o momento da avaliação.
     *
     * @param evaluatedAt o momento da avaliação
     */
    public void setEvaluatedAt(Instant evaluatedAt) { this.evaluatedAt = evaluatedAt; }
    /**
     * Devolve a conta de origem (relacionamento SENT).
     *
     * @return a conta de origem (relacionamento SENT)
     */
    public Conta getOrigem() { return origem; }
    /**
     * Define a conta de origem (relacionamento SENT).
     *
     * @param origem a conta de origem (relacionamento SENT)
     */
    public void setOrigem(Conta origem) { this.origem = origem; }
    /**
     * Devolve a conta de destino (relacionamento RECEIVED_BY).
     *
     * @return a conta de destino (relacionamento RECEIVED_BY)
     */
    public Conta getDestino() { return destino; }
    /**
     * Define a conta de destino (relacionamento RECEIVED_BY).
     *
     * @param destino a conta de destino (relacionamento RECEIVED_BY)
     */
    public void setDestino(Conta destino) { this.destino = destino; }
}
