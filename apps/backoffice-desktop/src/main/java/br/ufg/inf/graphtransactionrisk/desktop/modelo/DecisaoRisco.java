package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * Resultado da avaliação de risco de uma transação (tabela {@code risk_decision}).
 *
 * <p>É 1:1 com a transação: a chave primária é a própria transação. Guarda o score, a decisão, o momento da avaliação e as regras que dispararam.
 */
@Entity
@Table(name = "risk_decision")
public class DecisaoRisco {

    @Id
    @Column(name = "transaction_id")
    private Long id;

    @MapsId
    @OneToOne(optional = false)
    @JoinColumn(name = "transaction_id")
    private Transacao transacao;

    @Column(nullable = false)
    private int score;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Decisao decision;

    @Column(name = "evaluated_at", nullable = false)
    private Instant evaluatedAt = Instant.now();

    @ManyToMany
    @JoinTable(name = "risk_decision_rule",
            joinColumns = @JoinColumn(name = "transaction_id"),
            inverseJoinColumns = @JoinColumn(name = "rule_id"))
    private Set<RegraRisco> regras = new HashSet<>();

    public Long getId() { return id; }
    public Transacao getTransacao() { return transacao; }
    public void setTransacao(Transacao transacao) { this.transacao = transacao; }
    public int getScore() { return score; }
    public void setScore(int score) { this.score = score; }
    public Decisao getDecision() { return decision; }
    public void setDecision(Decisao decision) { this.decision = decision; }
    public Instant getEvaluatedAt() { return evaluatedAt; }
    public void setEvaluatedAt(Instant evaluatedAt) { this.evaluatedAt = evaluatedAt; }
    public Set<RegraRisco> getRegras() { return regras; }
}
