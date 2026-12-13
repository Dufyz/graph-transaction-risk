package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.Transacoes;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegraValorAltoTest {

    private final RegraValorAlto regra = new RegraValorAlto();

    @Test
    void disparaNoLimite() {
        assertTrue(regra.dispara(Transacoes.comValor("5000.00")));
        assertTrue(regra.dispara(Transacoes.comValor("5000")));
    }

    @Test
    void disparaAcimaDoLimite() {
        assertTrue(regra.dispara(Transacoes.comValor("12000.50")));
    }

    @Test
    void naoDisparaAbaixoDoLimite() {
        assertFalse(regra.dispara(Transacoes.comValor("4999.99")));
    }

    @Test
    void temCodigoEPesoDoCatalogo() {
        assertEquals("VALOR_ALTO", regra.codigo());
        assertEquals(30, regra.peso());
    }

    @Test
    void escalaDoValorNaoImporta() {
        assertTrue(regra.dispara(Transacoes.comValor("5000.000")));
        assertFalse(regra.dispara(Transacoes.comValor("4999.999")));
    }

    @Test
    void usaLimiteConfigurado() {
        RegraValorAlto configurada = new RegraValorAlto(new BigDecimal("1000"));

        assertTrue(configurada.dispara(Transacoes.comValor("1000.00")));
        assertFalse(configurada.dispara(Transacoes.comValor("999.99")));
    }
}
