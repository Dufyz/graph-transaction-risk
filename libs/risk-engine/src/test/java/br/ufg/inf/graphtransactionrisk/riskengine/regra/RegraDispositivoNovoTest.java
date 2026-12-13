package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafoFake;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacoes;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegraDispositivoNovoTest {

    private final ConsultasGrafoFake consultas = new ConsultasGrafoFake();
    private final RegraDispositivoNovo regra = new RegraDispositivoNovo(consultas);

    @Test
    void disparaQuandoContaNuncaUsouODispositivo() {
        consultas.primeiroUsoDispositivo = null;

        assertTrue(regra.dispara(Transacoes.padrao()));
        assertEquals("conta-a", consultas.ultimaConta);
    }

    @Test
    void disparaQuandoPrimeiroUsoFoiNasUltimas24Horas() {
        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofHours(2));

        assertTrue(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void naoDisparaParaDispositivoAntigo() {
        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofDays(2));

        assertFalse(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void naoDisparaSemDispositivo() {
        assertFalse(regra.dispara(Transacoes.semDispositivo()));
    }

    @Test
    void temCodigoEPesoDoCatalogo() {
        assertEquals("DISPOSITIVO_NOVO", regra.codigo());
        assertEquals(20, regra.peso());
    }

    @Test
    void naoDisparaQuandoPrimeiroUsoFoiExatamente24HorasAntes() {
        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofHours(24));

        assertFalse(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void disparaUmSegundoAntesDeCompletar24Horas() {
        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofHours(24)).plusSeconds(1);

        assertTrue(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void consultaOUsoDaContaDeOrigemComODispositivoDaTransacao() {
        regra.dispara(Transacoes.padrao());

        assertEquals("conta-a", consultas.ultimaConta);
        assertEquals("disp-1", consultas.ultimoDispositivo);
    }

    @Test
    void semDispositivoNaoConsultaOGrafo() {
        regra.dispara(Transacoes.semDispositivo());

        assertNull(consultas.ultimaConta);
    }

    @Test
    void usaJanelaConfigurada() {
        RegraDispositivoNovo configurada = new RegraDispositivoNovo(consultas, Duration.ofHours(1));

        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofMinutes(30));
        assertTrue(configurada.dispara(Transacoes.padrao()));

        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofHours(2));
        assertFalse(configurada.dispara(Transacoes.padrao()));
    }
}
