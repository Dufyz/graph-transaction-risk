package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class EstatisticasTest {

    private static List<Double> deUmA(int n) {
        List<Double> valores = new ArrayList<>(IntStream.rangeClosed(1, n).mapToObj(i -> (double) i).toList());
        Collections.shuffle(valores, new java.util.Random(7));
        return valores;
    }

    @Test
    void percentis_pelo_posto_mais_proximo() {
        Estatisticas e = Estatisticas.de(deUmA(100));

        assertEquals(50, e.percentil(50));
        assertEquals(95, e.percentil(95));
        assertEquals(99, e.percentil(99));
        assertEquals(100, e.percentil(100));
        assertEquals(1, e.percentil(0.1));
        assertEquals(100, e.maximo());
        assertEquals(50.5, e.media());
    }

    @Test
    void percentil_e_sempre_uma_amostra_real_sem_interpolacao() {
        Estatisticas e = Estatisticas.de(List.of(10.0, 20.0, 30.0));

        assertEquals(20, e.percentil(50)); // posto ceil(1.5) = 2
        assertEquals(30, e.percentil(95)); // posto ceil(2.85) = 3
    }

    @Test
    void ignora_nan_e_serie_vazia_devolve_nan() {
        Estatisticas e = Estatisticas.de(List.of(Double.NaN, 5.0, Double.NaN));
        assertEquals(1, e.quantidade());
        assertEquals(5, e.percentil(95));

        Estatisticas vazia = Estatisticas.de(List.of(Double.NaN));
        assertTrue(vazia.vazia());
        assertTrue(Double.isNaN(vazia.percentil(95)));
        assertTrue(Double.isNaN(vazia.maximo()));
        assertTrue(Double.isNaN(vazia.media()));
        assertTrue(Double.isNaN(vazia.fracaoAcimaDe(1)));
    }

    @Test
    void fracao_acima_do_limite_e_estrita() {
        Estatisticas e = Estatisticas.de(deUmA(10));

        assertEquals(0.3, e.fracaoAcimaDe(7), 1e-9);
        assertEquals(0.0, e.fracaoAcimaDe(10), 1e-9);
    }

    @Test
    void rejeita_percentil_fora_do_intervalo() {
        Estatisticas e = Estatisticas.de(deUmA(3));

        assertThrows(IllegalArgumentException.class, () -> e.percentil(0));
        assertThrows(IllegalArgumentException.class, () -> e.percentil(100.1));
    }
}
