package br.ufg.inf.graphtransactionrisk.riskengine;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TransacaoTest {

    private static final BigDecimal VALOR = new BigDecimal("10.00");
    private static final Instant MOMENTO = Transacoes.MOMENTO;

    @Test
    void exigeOsCamposObrigatorios() {
        assertCampo("id", () -> new Transacao(null, "a", "b", VALOR, "BRL", MOMENTO, "app", "d"));
        assertCampo("contaOrigemId", () -> new Transacao("t", null, "b", VALOR, "BRL", MOMENTO, "app", "d"));
        assertCampo("contaDestinoId", () -> new Transacao("t", "a", null, VALOR, "BRL", MOMENTO, "app", "d"));
        assertCampo("valor", () -> new Transacao("t", "a", "b", null, "BRL", MOMENTO, "app", "d"));
        assertCampo("momento", () -> new Transacao("t", "a", "b", VALOR, "BRL", null, "app", "d"));
    }

    @Test
    void moedaCanalEDispositivoSaoOpcionais() {
        assertDoesNotThrow(() -> new Transacao("t", "a", "b", VALOR, null, MOMENTO, null, null));
    }

    private static void assertCampo(String campo, Runnable criacao) {
        NullPointerException erro = assertThrows(NullPointerException.class, criacao::run);
        assertEquals(campo, erro.getMessage());
    }
}
