package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.desktop.investigacao.LayoutRede.Tipo;
import java.util.List;
import org.junit.jupiter.api.Test;

class LayoutRedeTest {

    private static final DispositivoCompartilhado ANALISADO =
            new DispositivoCompartilhado("d-1", "demo-dev-compartilhado-01", 4, List.of("a1", "a2", "a3", "a4"));

    private static List<ContaDoDispositivo> contas() {
        return List.of(
                new ContaDoDispositivo("a1", "DEMO-0001", "Ana"),
                new ContaDoDispositivo("a2", "DEMO-0002", "Bruno"),
                new ContaDoDispositivo("a3", "DEMO-0003", "Carla"),
                new ContaDoDispositivo("a4", "DEMO-0004", null));
    }

    @Test
    void anelComODispositivoNoCentroEAsContasEmVolta() {
        LayoutRede.Rede rede = LayoutRede.montar(ANALISADO, contas(), List.of(ANALISADO));

        assertEquals(1, rede.contar(Tipo.DISPOSITIVO_ANALISADO));
        assertEquals(4, rede.contar(Tipo.CONTA));
        assertEquals(0, rede.contar(Tipo.OUTRO_DISPOSITIVO));
        assertEquals(4, rede.arestas().size());
        LayoutRede.No centro = rede.nos().get(0);
        assertEquals(0, centro.x(), 1e-9);
        assertEquals(0, centro.y(), 1e-9);
        for (LayoutRede.No no : rede.nos().subList(1, 5)) {
            assertEquals(LayoutRede.RAIO_CONTAS_SEM_OUTROS, Math.hypot(no.x(), no.y()), 1e-9);
            assertTrue(rede.arestas().contains(new LayoutRede.Aresta("d:d-1", no.chave())));
        }
        assertEquals("DEMO-0001", rede.nos().get(1).rotulo());
        assertEquals("Ana", rede.nos().get(1).detalhe());
        assertEquals("", rede.nos().get(4).detalhe());
    }

    @Test
    void contasSemSobreposicao() {
        List<LayoutRede.No> nos = LayoutRede.montar(ANALISADO, contas(), List.of()).nos();

        for (int i = 1; i < nos.size(); i++) {
            for (int j = i + 1; j < nos.size(); j++) {
                assertTrue(Math.hypot(nos.get(i).x() - nos.get(j).x(), nos.get(i).y() - nos.get(j).y()) > 0.3);
            }
        }
    }

    @Test
    void outroDispositivoQueLigaAsMesmasContasApareceNoAnelExterno() {
        DispositivoCompartilhado outro = new DispositivoCompartilhado("d-2", "demo-dev-compartilhado-02", 3,
                List.of("a3", "a4", "x9"));
        DispositivoCompartilhado semRelacao = new DispositivoCompartilhado("d-3", "isolado", 2, List.of("y1", "y2"));

        LayoutRede.Rede rede = LayoutRede.montar(ANALISADO, contas(), List.of(ANALISADO, outro, semRelacao));

        assertEquals(1, rede.contar(Tipo.OUTRO_DISPOSITIVO));
        LayoutRede.No externo = rede.nos().stream().filter(n -> n.tipo() == Tipo.OUTRO_DISPOSITIVO).findFirst().orElseThrow();
        assertEquals("demo-dev-compartilhado-02", externo.rotulo());
        assertEquals(LayoutRede.RAIO_OUTROS, Math.hypot(externo.x(), externo.y()), 1e-9);
        rede.nos().stream().filter(n -> n.tipo() == Tipo.CONTA)
                .forEach(n -> assertEquals(LayoutRede.RAIO_CONTAS, Math.hypot(n.x(), n.y()), 1e-9));
        assertEquals(List.of(new LayoutRede.Aresta("d:d-2", "c:a3"), new LayoutRede.Aresta("d:d-2", "c:a4")),
                rede.arestas().subList(4, 6));
    }

    @Test
    void dispositivoSemFingerprintUsaOId() {
        DispositivoCompartilhado esboco = new DispositivoCompartilhado("uuid-123", null, 2, null);

        LayoutRede.Rede rede = LayoutRede.montar(esboco, List.of(), List.of());

        assertEquals("uuid-123", rede.nos().get(0).rotulo());
        assertEquals(1, rede.nos().size());
    }
}
