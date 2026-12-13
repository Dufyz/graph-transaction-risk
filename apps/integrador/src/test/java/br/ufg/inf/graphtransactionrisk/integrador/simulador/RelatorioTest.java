package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.simulador.ExecutorCarga.ResultadoFase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RelatorioTest {

    private static Amostra ok(TipoTransacao tipo, double latenciaMs, double motorMs, boolean completa, String... regras) {
        long nanos = (long) (latenciaMs * 1e6);
        return new Amostra(tipo, nanos, nanos, 200, completa, completa ? "APROVAR" : "REVISAR", List.of(regras),
                motorMs, 1.0, null);
    }

    /** 100 amostras de 1 a 100 ms (2 acima de 98 ms), 1 com tempo esgotado, e 1 erro. */
    private static ResultadoFase fase() {
        List<Amostra> amostras = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            amostras.add(ok(i % 2 == 0 ? TipoTransacao.NORMAL : TipoTransacao.CICLO, i, i / 2.0, i != 100,
                    i % 2 == 0 ? new String[0] : new String[] {"CICLO"}));
        }
        amostras.add(Amostra.falha(TipoTransacao.NORMAL, 1_000_000, 1_000_000, 500, "HTTP 500"));
        return new ResultadoFase("taxa-10", "10 req/s, laço aberto", amostras, Duration.ofSeconds(10));
    }

    @Test
    void tabela_de_fases_tem_percentis_erros_e_tempo_esgotado() {
        String tabela = new Relatorio(98).tabelaFases(List.of(fase()));

        assertTrue(tabela.contains("Acima de 98.0 ms"), tabela);
        assertTrue(tabela.contains("| taxa-10 | 10 req/s, laço aberto | 101 | 1 | 10.1 | 50.0 | 95.0 | 99.0 | 100.0 "
                + "| 2.0% | 47.5 | 1.0 | 1.0% |"), tabela);
    }

    @Test
    void tabela_por_perfil_e_de_decisoes() {
        Relatorio relatorio = new Relatorio(300);

        String porTipo = relatorio.tabelaPorTipo(List.of(fase()));
        assertTrue(porTipo.contains("| normal | 50 |"), porTipo);
        assertTrue(porTipo.contains("| ciclo | 50 |"), porTipo);
        assertTrue(porTipo.contains("CICLO (100.0%)"), porTipo);
        assertTrue(porTipo.contains("nenhuma"), porTipo);

        String decisoes = relatorio.tabelaDecisoes(List.of(fase()));
        assertTrue(decisoes.contains("| APROVAR | 99 | 99.0% |"), decisoes);
        assertTrue(decisoes.contains("| REVISAR | 1 | 1.0% |"), decisoes);
    }

    @Test
    void csv_tem_uma_linha_por_amostra(@TempDir Path pasta) throws IOException {
        Path csv = pasta.resolve("sub/amostras.csv");

        new Relatorio(300).gravarCsv(csv, List.of(fase()));

        List<String> linhas = Files.readAllLines(csv);
        assertEquals(102, linhas.size());
        assertEquals("fase,perfil,latencia_ms,servico_ms,motor_ms,gravacao_ms,status,completa,decisao,regras,erro",
                linhas.get(0));
        assertEquals("taxa-10,ciclo,1.000,1.000,0.500,1.000,200,true,APROVAR,CICLO,", linhas.get(1));
        assertEquals("taxa-10,normal,1.000,1.000,,,500,false,,,\"HTTP 500\"", linhas.get(101));
    }

    @Test
    void formata_nan_como_traco() {
        assertEquals("–", Relatorio.fmt(Double.NaN));
        assertEquals("–", Relatorio.pct(Double.NaN));
        assertEquals("12.3", Relatorio.fmt(12.34));
        assertEquals("50.0%", Relatorio.pct(0.5));
    }
}
