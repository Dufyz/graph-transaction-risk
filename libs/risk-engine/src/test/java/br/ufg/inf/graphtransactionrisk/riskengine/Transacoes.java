package br.ufg.inf.graphtransactionrisk.riskengine;

import java.math.BigDecimal;
import java.time.Instant;

public final class Transacoes {

    public static final Instant MOMENTO = Instant.parse("2026-11-27T14:00:00Z");

    private Transacoes() {
    }

    public static Transacao comValor(String valor) {
        return new Transacao("tx-1", "conta-a", "conta-b", new BigDecimal(valor), "BRL", MOMENTO, "app", "disp-1");
    }

    public static Transacao padrao() {
        return comValor("100.00");
    }

    public static Transacao semDispositivo() {
        return new Transacao("tx-1", "conta-a", "conta-b", new BigDecimal("100.00"), "BRL", MOMENTO, "app", null);
    }

    public static Transacao paraPropriaConta() {
        return new Transacao("tx-1", "conta-a", "conta-a", new BigDecimal("100.00"), "BRL", MOMENTO, "app", "disp-1");
    }
}
