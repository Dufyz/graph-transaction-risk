package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafoFake;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacoes;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegraVelocidadeTest {

    private final ConsultasGrafoFake consultas = new ConsultasGrafoFake();
    private final RegraVelocidade regra = new RegraVelocidade(consultas);

    @Test
    void disparaComCincoTransacoesNaUltimaHora() {
        consultas.transacoesEnviadas = 5;

        assertTrue(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void naoDisparaComQuatroTransacoes() {
        consultas.transacoesEnviadas = 4;

        assertFalse(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void consultaContaDeOrigemNaJanelaAnteriorATransacao() {
        regra.dispara(Transacoes.padrao());

        assertEquals("conta-a", consultas.ultimaConta);
        assertEquals(Transacoes.MOMENTO.minus(Duration.ofHours(1)), consultas.ultimoDesde);
        assertEquals(Transacoes.MOMENTO, consultas.ultimoAte);
    }

    @Test
    void temCodigoEPesoDoCatalogo() {
        assertEquals("VELOCIDADE", regra.codigo());
        assertEquals(25, regra.peso());
    }

    @Test
    void naoDisparaSemEnviosAnteriores() {
        consultas.transacoesEnviadas = 0;

        assertFalse(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void usaJanelaEMinimoConfigurados() {
        RegraVelocidade configurada = new RegraVelocidade(consultas, Duration.ofMinutes(10), 3);

        consultas.transacoesEnviadas = 3;
        assertTrue(configurada.dispara(Transacoes.padrao()));
        assertEquals(Transacoes.MOMENTO.minus(Duration.ofMinutes(10)), consultas.ultimoDesde);

        consultas.transacoesEnviadas = 2;
        assertFalse(configurada.dispara(Transacoes.padrao()));
    }
}
