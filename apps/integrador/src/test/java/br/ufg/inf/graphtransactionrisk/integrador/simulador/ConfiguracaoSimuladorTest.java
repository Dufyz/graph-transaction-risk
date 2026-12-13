package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConfiguracaoSimuladorTest {

    private static final String API = "http://localhost:8080";

    @Test
    void valores_padrao() {
        ConfiguracaoSimulador c = ConfiguracaoSimulador.deArgumentos(new String[0], API);

        assertEquals(API, c.api());
        assertEquals(10_000, c.contas());
        assertEquals(42, c.semente());
        assertTrue(c.carregar());
        assertEquals(MixTransacoes.PADRAO.toString(), c.mix().toString());
        assertEquals(500, c.aquecimento());
        assertEquals(List.of(10, 50, 100), c.taxas());
        assertEquals(Duration.ofSeconds(60), c.duracao());
        assertEquals(List.of(1, 10, 50), c.clientes());
        assertEquals(2_000, c.requisicoesConcorrencia());
        assertEquals(300, c.limiteMs());
        assertEquals(Path.of("target/simulador"), c.saida());
        assertFalse(c.manter());
    }

    @Test
    void aceita_argumentos_separados_ou_num_texto_so() {
        ConfiguracaoSimulador c = ConfiguracaoSimulador.deArgumentos(
                new String[] {"contas=200 taxas=5,20", "clientes=- mix=normal=1", "duracao=3", "carregar=false",
                        "api=http://api:9000", "limiteMs=150", "manter=true", "saida=/tmp/x"}, API);

        assertEquals(200, c.contas());
        assertEquals(List.of(5, 20), c.taxas());
        assertEquals(List.of(), c.clientes());
        assertEquals("normal=1", c.mix().toString());
        assertEquals(Duration.ofSeconds(3), c.duracao());
        assertFalse(c.carregar());
        assertEquals("http://api:9000", c.api());
        assertEquals(150, c.limiteMs());
        assertTrue(c.manter());
        assertEquals(Path.of("/tmp/x"), c.saida());
    }

    @Test
    void rejeita_argumentos_invalidos() {
        assertThrows(IllegalArgumentException.class, () -> ConfiguracaoSimulador.deArgumentos(new String[] {"contas"}, API));
        assertThrows(IllegalArgumentException.class, () -> ConfiguracaoSimulador.deArgumentos(new String[] {"cntas=1"}, API));
        assertThrows(IllegalArgumentException.class, () -> ConfiguracaoSimulador.deArgumentos(new String[] {"contas=5"}, API));
        assertThrows(IllegalArgumentException.class, () -> ConfiguracaoSimulador.deArgumentos(new String[] {"taxas=0"}, API));
        assertThrows(IllegalArgumentException.class, () -> ConfiguracaoSimulador.deArgumentos(new String[] {"duracao=0"}, API));
        assertThrows(IllegalArgumentException.class,
                () -> ConfiguracaoSimulador.deArgumentos(new String[] {"taxas=-", "clientes=-"}, API));
    }
}
