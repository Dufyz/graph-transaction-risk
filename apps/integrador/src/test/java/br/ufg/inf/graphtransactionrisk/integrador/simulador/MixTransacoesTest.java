package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MixTransacoesTest {

    @Test
    void le_pesos_e_tipos_omitidos_tem_peso_zero() {
        MixTransacoes mix = MixTransacoes.deTexto(" normal = 3 , CICLO=1 ");

        assertEquals(3, mix.peso(TipoTransacao.NORMAL));
        assertEquals(1, mix.peso(TipoTransacao.CICLO));
        assertEquals(0, mix.peso(TipoTransacao.VALOR_ALTO));
        assertEquals("normal=3,ciclo=1", mix.toString());
    }

    @Test
    void padrao_soma_cem_e_tem_todos_os_perfis() {
        int soma = 0;
        for (TipoTransacao tipo : TipoTransacao.values()) {
            assertTrue(MixTransacoes.PADRAO.peso(tipo) > 0, tipo.nome());
            soma += MixTransacoes.PADRAO.peso(tipo);
        }
        assertEquals(100, soma);
        assertEquals(MixTransacoes.PADRAO.toString(), MixTransacoes.deTexto(MixTransacoes.PADRAO.toString()).toString());
    }

    @Test
    void sorteio_segue_as_proporcoes_e_nunca_devolve_peso_zero() {
        MixTransacoes mix = MixTransacoes.deTexto("normal=80,valor_alto=20");
        Random rnd = new Random(1);
        Map<TipoTransacao, Integer> contagem = new EnumMap<>(TipoTransacao.class);
        for (int i = 0; i < 10_000; i++) {
            contagem.merge(mix.sortear(rnd), 1, Integer::sum);
        }

        assertEquals(2, contagem.size());
        assertEquals(0.8, contagem.get(TipoTransacao.NORMAL) / 10_000.0, 0.02);
        assertEquals(0.2, contagem.get(TipoTransacao.VALOR_ALTO) / 10_000.0, 0.02);
    }

    @Test
    void rejeita_texto_invalido() {
        assertThrows(IllegalArgumentException.class, () -> MixTransacoes.deTexto("normal"));
        assertThrows(IllegalArgumentException.class, () -> MixTransacoes.deTexto("pix=10"));
        assertThrows(IllegalArgumentException.class, () -> MixTransacoes.deTexto("normal=-1"));
        assertThrows(IllegalArgumentException.class, () -> MixTransacoes.deTexto("normal=0"));
        assertThrows(IllegalArgumentException.class, () -> MixTransacoes.deTexto(""));
        assertThrows(NumberFormatException.class, () -> MixTransacoes.deTexto("normal=muito"));
    }
}
