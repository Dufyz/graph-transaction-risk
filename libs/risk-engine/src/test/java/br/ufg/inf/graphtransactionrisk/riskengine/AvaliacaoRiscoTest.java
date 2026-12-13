package br.ufg.inf.graphtransactionrisk.riskengine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AvaliacaoRiscoTest {

    @Test
    void guardaCopiaImutavelDasRegras() {
        List<String> regras = new ArrayList<>(List.of("VALOR_ALTO"));
        AvaliacaoRisco avaliacao = new AvaliacaoRisco("tx-1", 30, Decisao.APROVAR, regras, true);

        regras.add("CICLO");

        assertEquals(List.of("VALOR_ALTO"), avaliacao.regras());
        assertThrows(UnsupportedOperationException.class, () -> avaliacao.regras().add("CICLO"));
    }

    @Test
    void exigeIdDecisaoERegras() {
        List<String> regras = List.of();
        assertThrows(NullPointerException.class, () -> new AvaliacaoRisco(null, 0, Decisao.APROVAR, regras, true));
        assertThrows(NullPointerException.class, () -> new AvaliacaoRisco("tx-1", 0, null, regras, true));
        assertThrows(NullPointerException.class, () -> new AvaliacaoRisco("tx-1", 0, Decisao.APROVAR, null, true));
    }
}
