package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.simulador.ExecutorCarga.ResultadoFase;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ExecutorCargaTest {

    private static List<TransacaoSimulada> transacoes(int n) {
        return IntStream.range(0, n).mapToObj(i -> new TransacaoSimulada(UUID.randomUUID(), TipoTransacao.NORMAL,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, "app", Instant.EPOCH))
                .toList();
    }

    /** Avaliador falso: espera {@code atrasoMs} e responde 200, medindo a partir do instante agendado. */
    private static ExecutorCarga.Avaliador comAtraso(long atrasoMs) {
        return (t, agendado) -> {
            long inicio = System.nanoTime();
            dormir(atrasoMs);
            long fim = System.nanoTime();
            return new Amostra(t.tipo(), fim - agendado, fim - inicio, 200, true, "APROVAR", List.of(), 1, 1, null);
        };
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void taxa_fixa_envia_todas_no_ritmo_agendado() {
        ResultadoFase fase = new ExecutorCarga(comAtraso(1)).taxaFixa("t", transacoes(40), 200);

        assertEquals(40, fase.amostras().size());
        // 40 requisições a 200 req/s: a última sai ~195 ms depois da primeira
        assertTrue(fase.duracao().toMillis() >= 190, "duração " + fase.duracao());
        assertEquals("200 req/s, laço aberto", fase.descricao());
    }

    @Test
    void taxa_fixa_nao_espera_respostas_lentas_para_enviar_as_seguintes() {
        AtomicInteger simultaneas = new AtomicInteger();
        AtomicInteger maximo = new AtomicInteger();
        ExecutorCarga.Avaliador lento = (t, agendado) -> {
            maximo.accumulateAndGet(simultaneas.incrementAndGet(), Math::max);
            dormir(200);
            simultaneas.decrementAndGet();
            long fim = System.nanoTime();
            return new Amostra(t.tipo(), fim - agendado, 0, 200, true, "APROVAR", List.of(), 1, 1, null);
        };

        ResultadoFase fase = new ExecutorCarga(lento).taxaFixa("t", transacoes(20), 100);

        // a 100 req/s, 20 requisições de 200 ms ficam em voo ao mesmo tempo (laço aberto)
        assertTrue(maximo.get() >= 10, "máximo em voo: " + maximo.get());
        assertTrue(fase.duracao().toMillis() < 1_500, "o laço aberto não serializa: " + fase.duracao());
    }

    @Test
    void latencia_em_laco_aberto_conta_a_partir_do_instante_agendado() {
        ExecutorCarga.Avaliador atrasaEnvio = (t, agendado) -> {
            dormir(50); // simula o cliente atrasado antes de enviar
            long fim = System.nanoTime();
            return new Amostra(t.tipo(), fim - agendado, 0, 200, true, "APROVAR", List.of(), 1, 1, null);
        };

        ResultadoFase fase = new ExecutorCarga(atrasaEnvio).taxaFixa("t", transacoes(5), 50);

        fase.amostras().forEach(a -> assertTrue(a.latenciaMs() >= 50, "latência " + a.latenciaMs()));
    }

    @Test
    void concorrencia_fixa_avalia_cada_transacao_uma_vez_sem_passar_do_limite_de_clientes() {
        AtomicInteger simultaneas = new AtomicInteger();
        AtomicInteger maximo = new AtomicInteger();
        Set<UUID> vistas = ConcurrentHashMap.newKeySet();
        ExecutorCarga.Avaliador contador = (t, agendado) -> {
            maximo.accumulateAndGet(simultaneas.incrementAndGet(), Math::max);
            vistas.add(t.id());
            dormir(5);
            simultaneas.decrementAndGet();
            return new Amostra(t.tipo(), System.nanoTime() - agendado, 0, 200, true, "APROVAR", List.of(), 1, 1, null);
        };
        List<TransacaoSimulada> lista = transacoes(60);

        ResultadoFase fase = new ExecutorCarga(contador).concorrenciaFixa("c", lista, 3);

        assertEquals(60, fase.amostras().size());
        assertEquals(lista.stream().map(TransacaoSimulada::id).collect(Collectors.toSet()), vistas);
        assertTrue(maximo.get() <= 3, "máximo em voo: " + maximo.get());
        assertTrue(fase.throughput() > 0);
    }

    @Test
    void rejeita_taxa_ou_clientes_nao_positivos() {
        ExecutorCarga executor = new ExecutorCarga(comAtraso(0));

        assertThrows(IllegalArgumentException.class, () -> executor.taxaFixa("t", transacoes(1), 0));
        assertThrows(IllegalArgumentException.class, () -> executor.concorrenciaFixa("c", transacoes(1), 0));
        assertThrows(NullPointerException.class, () -> new ExecutorCarga(null));
    }
}
