package br.ufg.inf.graphtransactionrisk.riskengine;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotorRiscoTest {

    private static final Transacao TRANSACAO = Transacoes.padrao();

    @Test
    void aprovaQuandoNenhumaRegraDispara() {
        MotorRisco motor = new MotorRisco(List.of(regra("A", 30, false), regra("B", 40, false)));

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertEquals("tx-1", avaliacao.transacaoId());
        assertEquals(0, avaliacao.score());
        assertEquals(Decisao.APROVAR, avaliacao.decisao());
        assertEquals(List.of(), avaliacao.regras());
        assertTrue(avaliacao.completa());
    }

    @Test
    void somaOsPesosDasRegrasQueDisparam() {
        MotorRisco motor = new MotorRisco(List.of(
                regra("A", 30, true), regra("B", 25, false), regra("C", 20, true)));

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertEquals(50, avaliacao.score());
        assertEquals(Decisao.REVISAR, avaliacao.decisao());
        assertEquals(List.of("A", "C"), avaliacao.regras());
    }

    @Test
    void bloqueiaQuandoScoreAtingeOLimite() {
        MotorRisco motor = new MotorRisco(List.of(regra("A", 40, true), regra("B", 30, true)));

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertEquals(70, avaliacao.score());
        assertEquals(Decisao.BLOQUEAR, avaliacao.decisao());
    }

    @Test
    void limitaScoreEmCem() {
        MotorRisco motor = new MotorRisco(List.of(
                regra("A", 40, true), regra("B", 40, true), regra("C", 40, true)));

        assertEquals(100, motor.avaliar(TRANSACAO).score());
    }

    @Test
    void revisaQuandoRegraNaoTerminaNoTempoLimite() {
        CountDownLatch liberar = new CountDownLatch(1);
        MotorRisco motor = new MotorRisco(
                List.of(regra("A", 30, true), regraBloqueada("LENTA", 40, liberar)),
                Duration.ofMillis(100), 40, 70, Executors.newVirtualThreadPerTaskExecutor());

        long inicio = System.nanoTime();
        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);
        long decorridoMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio);
        liberar.countDown();

        assertTrue(decorridoMs < 1000, "avaliação levou " + decorridoMs + " ms");
        assertEquals(30, avaliacao.score());
        assertEquals(Decisao.REVISAR, avaliacao.decisao());
        assertEquals(List.of("A", MotorRisco.TEMPO_ESGOTADO), avaliacao.regras());
        assertFalse(avaliacao.completa());
    }

    @Test
    void mantemBloqueioQuandoScoreParcialJaBloqueia() {
        CountDownLatch liberar = new CountDownLatch(1);
        MotorRisco motor = new MotorRisco(
                List.of(regra("A", 40, true), regra("B", 30, true), regraBloqueada("LENTA", 20, liberar)),
                Duration.ofMillis(100), 40, 70, Executors.newVirtualThreadPerTaskExecutor());

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);
        liberar.countDown();

        assertEquals(70, avaliacao.score());
        assertEquals(Decisao.BLOQUEAR, avaliacao.decisao());
        assertFalse(avaliacao.completa());
    }

    @Test
    void revisaQuandoRegraFalha() {
        Regra comErro = new RegraFixa("ERRO", 10, () -> {
            throw new IllegalStateException("neo4j indisponível");
        });
        MotorRisco motor = new MotorRisco(List.of(comErro));

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertEquals(0, avaliacao.score());
        assertEquals(Decisao.REVISAR, avaliacao.decisao());
        assertEquals(List.of(MotorRisco.TEMPO_ESGOTADO), avaliacao.regras());
        assertFalse(avaliacao.completa());
    }

    @Test
    void padraoUsaAsCincoRegrasDoCatalogo() {
        MotorRisco motor = MotorRisco.padrao(new ConsultasGrafoFake());

        List<String> codigos = motor.regras().stream().map(Regra::codigo).toList();

        assertEquals(List.of("VELOCIDADE", "VALOR_ALTO", "DISPOSITIVO_NOVO", "DISPOSITIVO_COMPARTILHADO", "CICLO"),
                codigos);
    }

    @Test
    void padraoAvaliaTransacaoDeAltoRiscoComoBloqueio() {
        ConsultasGrafoFake consultas = new ConsultasGrafoFake();
        consultas.existeCaminho = true;
        MotorRisco motor = MotorRisco.padrao(consultas);
        consultas.primeiroUsoDispositivo = Transacoes.MOMENTO.minus(Duration.ofDays(30));

        AvaliacaoRisco avaliacao = motor.avaliar(Transacoes.comValor("8000.00"));

        assertEquals(70, avaliacao.score());
        assertEquals(Decisao.BLOQUEAR, avaliacao.decisao());
        assertEquals(List.of("VALOR_ALTO", "CICLO"), avaliacao.regras());
        assertTrue(avaliacao.completa());
    }

    @Test
    void rejeitaLimitesInvalidos() {
        List<Regra> regras = List.of();
        assertThrows(IllegalArgumentException.class,
                () -> new MotorRisco(regras, Duration.ofMillis(300), 80, 70, Runnable::run));
        assertThrows(IllegalArgumentException.class,
                () -> new MotorRisco(regras, Duration.ZERO, 40, 70, Runnable::run));
    }

    private static Regra regra(String codigo, int peso, boolean dispara) {
        return new RegraFixa(codigo, peso, () -> dispara);
    }

    private static Regra regraBloqueada(String codigo, int peso, CountDownLatch liberar) {
        return new RegraFixa(codigo, peso, () -> {
            try {
                liberar.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        });
    }

    private interface Resultado {
        boolean obter();
    }

    private record RegraFixa(String codigo, int peso, Resultado resultado) implements Regra {

        @Override
        public boolean dispara(Transacao transacao) {
            return resultado.obter();
        }
    }

    @Test
    void parametrosPadraoSeguemOCatalogo() {
        assertEquals(Duration.ofMillis(300), MotorRisco.TEMPO_LIMITE_PADRAO);
        assertEquals(40, MotorRisco.LIMITE_REVISAR_PADRAO);
        assertEquals(70, MotorRisco.LIMITE_BLOQUEAR_PADRAO);
        assertEquals(100, MotorRisco.SCORE_MAXIMO);
    }

    @Test
    void semRegrasAprovaComScoreZero() {
        AvaliacaoRisco avaliacao = new MotorRisco(List.of()).avaliar(TRANSACAO);

        assertEquals(0, avaliacao.score());
        assertEquals(Decisao.APROVAR, avaliacao.decisao());
        assertTrue(avaliacao.completa());
    }

    @Test
    void usaOsLimitesConfigurados() {
        MotorRisco motor = new MotorRisco(List.of(regra("A", 30, true)), Duration.ofMillis(300), 20, 30,
                Runnable::run);

        assertEquals(Decisao.BLOQUEAR, motor.avaliar(TRANSACAO).decisao());
    }

    @Test
    void executaAsRegrasEmParalelo() {
        // cada regra só dispara se as três estiverem rodando ao mesmo tempo
        int quantidade = 3;
        CountDownLatch todasRodando = new CountDownLatch(quantidade);
        List<Regra> regras = new ArrayList<>();
        for (int i = 0; i < quantidade; i++) {
            regras.add(new RegraFixa("R" + i, 10, () -> {
                todasRodando.countDown();
                return aguardar(todasRodando);
            }));
        }
        MotorRisco motor = new MotorRisco(regras, Duration.ofSeconds(5), 40, 70,
                Executors.newVirtualThreadPerTaskExecutor());

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertTrue(avaliacao.completa());
        assertEquals(30, avaliacao.score());
    }

    @Test
    void codigosSeguemAOrdemDasRegrasEnaoADeTermino() {
        CountDownLatch segundaTerminou = new CountDownLatch(1);
        Regra primeira = new RegraFixa("PRIMEIRA", 10, () -> aguardar(segundaTerminou));
        Regra segunda = new RegraFixa("SEGUNDA", 10, () -> {
            segundaTerminou.countDown();
            return true;
        });
        MotorRisco motor = new MotorRisco(List.of(primeira, segunda), Duration.ofSeconds(5), 40, 70,
                Executors.newVirtualThreadPerTaskExecutor());

        assertEquals(List.of("PRIMEIRA", "SEGUNDA"), motor.avaliar(TRANSACAO).regras());
    }

    @Test
    void falhaDeUmaRegraNaoImpedeAsOutras() {
        MotorRisco motor = new MotorRisco(List.of(regra("A", 30, true), regraComErro(), regra("B", 20, true)));

        AvaliacaoRisco avaliacao = motor.avaliar(TRANSACAO);

        assertEquals(50, avaliacao.score());
        assertEquals(Decisao.REVISAR, avaliacao.decisao());
        assertEquals(List.of("A", "B", MotorRisco.TEMPO_ESGOTADO), avaliacao.regras());
        assertFalse(avaliacao.completa());
    }

    @Test
    void tempoEsgotadoApareceUmaUnicaVez() {
        MotorRisco motor = new MotorRisco(List.of(regraComErro(), regraComErro()));

        assertEquals(List.of(MotorRisco.TEMPO_ESGOTADO), motor.avaliar(TRANSACAO).regras());
    }

    @Test
    void regrasSaoCopiadasEImutaveis() {
        List<Regra> regras = new ArrayList<>(List.of(regra("A", 10, true)));
        MotorRisco motor = new MotorRisco(regras);

        regras.add(regra("B", 10, true));

        assertEquals(1, motor.regras().size());
        assertThrows(UnsupportedOperationException.class, () -> motor.regras().add(regra("C", 10, true)));
    }

    @Test
    void rejeitaArgumentosNulosEForaDaFaixa() {
        List<Regra> regras = List.of();
        Duration tempo = Duration.ofMillis(300);
        assertThrows(NullPointerException.class, () -> new MotorRisco(null));
        assertThrows(NullPointerException.class, () -> new MotorRisco(regras, null, 40, 70, Runnable::run));
        assertThrows(NullPointerException.class, () -> new MotorRisco(regras, tempo, 40, 70, null));
        assertThrows(IllegalArgumentException.class,
                () -> new MotorRisco(regras, Duration.ofMillis(-1), 40, 70, Runnable::run));
        assertThrows(IllegalArgumentException.class, () -> new MotorRisco(regras, tempo, -1, 70, Runnable::run));
        assertThrows(IllegalArgumentException.class, () -> new MotorRisco(regras, tempo, 40, 101, Runnable::run));
        assertThrows(NullPointerException.class, () -> new MotorRisco(regras).avaliar(null));
    }

    private static Regra regraComErro() {
        return new RegraFixa("ERRO", 10, () -> {
            throw new IllegalStateException("neo4j indisponível");
        });
    }

    private static boolean aguardar(CountDownLatch latch) {
        try {
            return latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
