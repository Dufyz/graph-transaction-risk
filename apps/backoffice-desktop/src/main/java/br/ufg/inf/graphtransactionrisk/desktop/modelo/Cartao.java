package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDate;

/**
 * Cartão de uma conta (tabela {@code card}). Guarda só os quatro últimos dígitos, a bandeira e a validade.
 */
@Entity
@Table(name = "card")
public class Cartao {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "last_digits", nullable = false, length = 4)
    private String lastDigits;

    @Column(nullable = false, length = 30)
    private String brand;

    @Column(name = "expires_at", nullable = false)
    private LocalDate expiresAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Conta conta;

    public Long getId() { return id; }
    public String getLastDigits() { return lastDigits; }
    public void setLastDigits(String lastDigits) { this.lastDigits = lastDigits; }
    public String getBrand() { return brand; }
    public void setBrand(String brand) { this.brand = brand; }
    public LocalDate getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDate expiresAt) { this.expiresAt = expiresAt; }
    public Conta getConta() { return conta; }
    public void setConta(Conta conta) { this.conta = conta; }
}
