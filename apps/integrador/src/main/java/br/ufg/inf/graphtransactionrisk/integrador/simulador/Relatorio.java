package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import br.ufg.inf.graphtransactionrisk.integrador.simulador.ExecutorCarga.ResultadoFase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;

/**
 * Resumo em Markdown das fases medidas (percentis, erros, tempo esgotado, por perfil de transação)
 * e um CSV com cada amostra, para análise posterior.
 */
public final class Relatorio {

    private final double limiteMs;

    /**
     * Relatório que conta as amostras acima do tempo limite.
     *
     * @param limiteMs tempo limite da avaliação (o {@code risco.tempo-limite-ms} da risk-api)
     */
    public Relatorio(double limiteMs) {
        this.limiteMs = limiteMs;
    }

    /**
     * Tabela com uma linha por fase.
     *
     * @param fases fases medidas
     * @return tabela em Markdown
     */
    public String tabelaFases(List<ResultadoFase> fases) {
        StringBuilder sb = new StringBuilder();
        sb.append("| Fase | Carga | Requisições | Erros | Throughput (req/s) | p50 (ms) | p95 (ms) | p99 (ms) "
                + "| Máx. (ms) | Acima de ").append(fmt(limiteMs)).append(" ms | p95 motor (ms) | p95 gravação (ms) "
                + "| Tempo esgotado |\n");
        sb.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (ResultadoFase fase : fases) {
            List<Amostra> ok = sucessos(fase.amostras());
            Estatisticas lat = serie(ok, Amostra::latenciaMs);
            sb.append("| ").append(fase.nome())
                    .append(" | ").append(fase.descricao())
                    .append(" | ").append(fase.amostras().size())
                    .append(" | ").append(fase.amostras().size() - ok.size())
                    .append(" | ").append(fmt(fase.throughput()))
                    .append(" | ").append(fmt(lat.percentil(50)))
                    .append(" | ").append(fmt(lat.percentil(95)))
                    .append(" | ").append(fmt(lat.percentil(99)))
                    .append(" | ").append(fmt(lat.maximo()))
                    .append(" | ").append(pct(lat.fracaoAcimaDe(limiteMs)))
                    .append(" | ").append(fmt(serie(ok, Amostra::motorMs).percentil(95)))
                    .append(" | ").append(fmt(serie(ok, Amostra::gravacaoMs).percentil(95)))
                    .append(" | ").append(pct(fracaoIncompletas(ok)))
                    .append(" |\n");
        }
        return sb.toString();
    }

    /**
     * Tabela por perfil de transação, juntando as amostras de todas as fases.
     *
     * @param fases fases medidas
     * @return tabela em Markdown
     */
    public String tabelaPorTipo(List<ResultadoFase> fases) {
        Map<TipoTransacao, List<Amostra>> porTipo = new EnumMap<>(TipoTransacao.class);
        for (ResultadoFase fase : fases) {
            for (Amostra a : sucessos(fase.amostras())) {
                porTipo.computeIfAbsent(a.tipo(), t -> new ArrayList<>()).add(a);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("| Perfil | Requisições | p50 motor (ms) | p95 motor (ms) | p95 latência (ms) | Tempo esgotado "
                + "| Regras mais acionadas |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---|\n");
        for (Map.Entry<TipoTransacao, List<Amostra>> e : porTipo.entrySet()) {
            List<Amostra> lista = e.getValue();
            Estatisticas motor = serie(lista, Amostra::motorMs);
            sb.append("| ").append(e.getKey().nome())
                    .append(" | ").append(lista.size())
                    .append(" | ").append(fmt(motor.percentil(50)))
                    .append(" | ").append(fmt(motor.percentil(95)))
                    .append(" | ").append(fmt(serie(lista, Amostra::latenciaMs).percentil(95)))
                    .append(" | ").append(pct(fracaoIncompletas(lista)))
                    .append(" | ").append(regrasMaisAcionadas(lista))
                    .append(" |\n");
        }
        return sb.toString();
    }

    /**
     * Distribuição das decisões em todas as fases.
     *
     * @param fases fases medidas
     * @return tabela em Markdown
     */
    public String tabelaDecisoes(List<ResultadoFase> fases) {
        Map<String, Integer> contagem = new TreeMap<>();
        int total = 0;
        for (ResultadoFase fase : fases) {
            for (Amostra a : sucessos(fase.amostras())) {
                contagem.merge(a.decisao(), 1, Integer::sum);
                total++;
            }
        }
        StringBuilder sb = new StringBuilder("| Decisão | Quantidade | % |\n|---|---:|---:|\n");
        for (Map.Entry<String, Integer> e : contagem.entrySet()) {
            sb.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" | ")
                    .append(pct(e.getValue() / (double) total)).append(" |\n");
        }
        return sb.toString();
    }

    /**
     * Grava uma linha por amostra de cada fase.
     *
     * @param arquivo CSV de saída
     * @param fases   fases medidas
     */
    public void gravarCsv(Path arquivo, List<ResultadoFase> fases) {
        StringBuilder sb = new StringBuilder(
                "fase,perfil,latencia_ms,servico_ms,motor_ms,gravacao_ms,status,completa,decisao,regras,erro\n");
        for (ResultadoFase fase : fases) {
            for (Amostra a : fase.amostras()) {
                sb.append(fase.nome()).append(',')
                        .append(a.tipo().nome()).append(',')
                        .append(fmt3(a.latenciaMs())).append(',')
                        .append(fmt3(a.servicoMs())).append(',')
                        .append(fmt3(a.motorMs())).append(',')
                        .append(fmt3(a.gravacaoMs())).append(',')
                        .append(a.status()).append(',')
                        .append(a.completa()).append(',')
                        .append(a.decisao() == null ? "" : a.decisao()).append(',')
                        .append(String.join(";", a.regras())).append(',')
                        .append(a.erro() == null ? "" : '"' + a.erro().replace("\"", "'") + '"')
                        .append('\n');
            }
        }
        escrever(arquivo, sb.toString());
    }

    static void escrever(Path arquivo, String conteudo) {
        try {
            Files.createDirectories(arquivo.toAbsolutePath().getParent());
            Files.writeString(arquivo, conteudo);
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível gravar " + arquivo, e);
        }
    }

    private static List<Amostra> sucessos(List<Amostra> amostras) {
        return amostras.stream().filter(Amostra::sucesso).toList();
    }

    private static Estatisticas serie(List<Amostra> amostras, ToDoubleFunction<Amostra> valor) {
        return Estatisticas.de(amostras.stream().map(a -> valor.applyAsDouble(a)).toList());
    }

    private static double fracaoIncompletas(List<Amostra> amostras) {
        return amostras.isEmpty() ? Double.NaN
                : amostras.stream().filter(a -> !a.completa()).count() / (double) amostras.size();
    }

    private static String regrasMaisAcionadas(List<Amostra> amostras) {
        Map<String, Integer> contagem = new TreeMap<>();
        amostras.forEach(a -> a.regras().forEach(r -> contagem.merge(r, 1, Integer::sum)));
        if (contagem.isEmpty()) {
            return "nenhuma";
        }
        return contagem.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(3)
                .map(e -> e.getKey() + " (" + pct(e.getValue() / (double) amostras.size()) + ")")
                .reduce((a, b) -> a + ", " + b)
                .orElseThrow();
    }

    static String fmt(double valor) {
        return Double.isNaN(valor) ? "–" : String.format(Locale.ROOT, "%.1f", valor);
    }

    private static String fmt3(double valor) {
        return Double.isNaN(valor) ? "" : String.format(Locale.ROOT, "%.3f", valor);
    }

    static String pct(double fracao) {
        return Double.isNaN(fracao) ? "–" : String.format(Locale.ROOT, "%.1f%%", fracao * 100);
    }
}
