package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class LerValorTest {

    @Test
    void aceitaVirgulaEArredondaParaDuasCasas() {
        assertEquals(new BigDecimal("1500.00"), TransacaoControlador.lerValor("1500,00"));
        assertEquals(new BigDecimal("0.01"), TransacaoControlador.lerValor("0,005"));
        assertEquals(new BigDecimal("12.35"), TransacaoControlador.lerValor(" 12.345 "));
    }

    @Test
    void rejeitaValorQueArredondaParaZero() {
        assertThrows(IllegalArgumentException.class, () -> TransacaoControlador.lerValor("0,004"));
        assertThrows(IllegalArgumentException.class, () -> TransacaoControlador.lerValor("0"));
        assertThrows(IllegalArgumentException.class, () -> TransacaoControlador.lerValor("-5"));
    }

    @Test
    void rejeitaTextoQueNaoEhNumero() {
        assertThrows(IllegalArgumentException.class, () -> TransacaoControlador.lerValor("abc"));
    }
}
