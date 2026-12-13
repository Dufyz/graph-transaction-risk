package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafoFake;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacoes;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegraCicloTest {

    private final ConsultasGrafoFake consultas = new ConsultasGrafoFake();
    private final RegraCiclo regra = new RegraCiclo(consultas);

    @Test
    void disparaQuandoExisteCaminhoDeVoltaParaAOrigem() {
        consultas.existeCaminho = true;

        assertTrue(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void naoDisparaSemCaminhoDeVolta() {
        consultas.existeCaminho = false;

        assertFalse(regra.dispara(Transacoes.padrao()));
    }

    @Test
    void procuraCaminhoDoDestinoAteAOrigemComDuasAQuatroTransferencias() {
        regra.dispara(Transacoes.padrao());

        assertEquals("conta-b", consultas.ultimaConta);
        assertEquals("conta-a", consultas.ultimaContaFinal);
        assertEquals(Transacoes.MOMENTO.minus(Duration.ofDays(7)), consultas.ultimoDesde);
        assertEquals(2, consultas.ultimoMinTransferencias);
        assertEquals(4, consultas.ultimoMaxTransferencias);
    }

    @Test
    void naoDisparaParaTransferenciaParaAPropriaConta() {
        consultas.existeCaminho = true;

        assertFalse(regra.dispara(Transacoes.paraPropriaConta()));
        assertNull(consultas.ultimaConta);
    }

    @Test
    void rejeitaFaixaDeContasInvalida() {
        assertThrows(IllegalArgumentException.class, () -> new RegraCiclo(consultas, Duration.ofDays(7), 1, 5));
        assertThrows(IllegalArgumentException.class, () -> new RegraCiclo(consultas, Duration.ofDays(7), 5, 3));
    }

    @Test
    void temCodigoEPesoDoCatalogo() {
        assertEquals("CICLO", regra.codigo());
        assertEquals(40, regra.peso());
    }

    @Test
    void usaJanelaEFaixaDeContasConfiguradas() {
        RegraCiclo configurada = new RegraCiclo(consultas, Duration.ofDays(3), 4, 6);

        configurada.dispara(Transacoes.padrao());

        assertEquals(Transacoes.MOMENTO.minus(Duration.ofDays(3)), consultas.ultimoDesde);
        assertEquals(3, consultas.ultimoMinTransferencias);
        assertEquals(5, consultas.ultimoMaxTransferencias);
    }

    @Test
    void cicloDeDuasContasProcuraUmaTransferenciaDeVolta() {
        RegraCiclo configurada = new RegraCiclo(consultas, Duration.ofDays(7), 2, 2);

        configurada.dispara(Transacoes.padrao());

        assertEquals(1, consultas.ultimoMinTransferencias);
        assertEquals(1, consultas.ultimoMaxTransferencias);
    }
}
