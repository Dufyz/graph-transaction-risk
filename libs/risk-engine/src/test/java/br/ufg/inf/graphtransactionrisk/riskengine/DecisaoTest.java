package br.ufg.inf.graphtransactionrisk.riskengine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DecisaoTest {

    @Test
    void aprovaAbaixoDoLimiteDeRevisao() {
        assertEquals(Decisao.APROVAR, Decisao.paraScore(0, 40, 70));
        assertEquals(Decisao.APROVAR, Decisao.paraScore(39, 40, 70));
    }

    @Test
    void revisaEntreOsLimites() {
        assertEquals(Decisao.REVISAR, Decisao.paraScore(40, 40, 70));
        assertEquals(Decisao.REVISAR, Decisao.paraScore(69, 40, 70));
    }

    @Test
    void bloqueiaAPartirDoLimiteDeBloqueio() {
        assertEquals(Decisao.BLOQUEAR, Decisao.paraScore(70, 40, 70));
        assertEquals(Decisao.BLOQUEAR, Decisao.paraScore(100, 40, 70));
    }

    @Test
    void respeitaLimitesConfigurados() {
        assertEquals(Decisao.APROVAR, Decisao.paraScore(19, 20, 50));
        assertEquals(Decisao.REVISAR, Decisao.paraScore(20, 20, 50));
        assertEquals(Decisao.BLOQUEAR, Decisao.paraScore(50, 20, 50));
    }

    @Test
    void semFaixaDeRevisaoQuandoOsLimitesSaoIguais() {
        assertEquals(Decisao.APROVAR, Decisao.paraScore(49, 50, 50));
        assertEquals(Decisao.BLOQUEAR, Decisao.paraScore(50, 50, 50));
    }
}
