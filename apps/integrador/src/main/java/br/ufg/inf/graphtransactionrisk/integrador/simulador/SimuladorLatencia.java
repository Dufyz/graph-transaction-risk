package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import br.ufg.inf.graphtransactionrisk.integrador.massa.CargaDemo;
import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa;
import br.ufg.inf.graphtransactionrisk.integrador.massa.GeradorMassa;
import br.ufg.inf.graphtransactionrisk.integrador.simulador.ExecutorCarga.ResultadoFase;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Simulador de transações e medição de latência de {@code POST /transactions/evaluate}.
 *
 * <p>Pré-requisitos: Neo4j no ar ({@code docker compose up -d neo4j}) e a risk-api rodando
 * ({@code mvn -pl apps/risk-api spring-boot:run}). Uso:
 * {@code mvn -pl apps/integrador -am install -DskipTests} uma vez e depois
 * {@code mvn -pl apps/integrador exec:java@simulador -Dexec.args="contas=10000 taxas=10,50,100"}.
 * Parâmetros em {@link ConfiguracaoSimulador}; método e resultados em docs/latencia.md.
 *
 * <p>Etapas: carrega no Neo4j uma massa com prefixo {@code sim} ({@link GeradorMassa}), aquece a API,
 * roda as fases em laço aberto (taxa fixa) e em laço fechado (concorrência fixa) e grava
 * {@code resumo.md} e {@code amostras.csv} na pasta de saída. As transações de cada fase são gravadas
 * no grafo antes da fase, para que a medição inclua só a chamada à API; no fim, as transações
 * simuladas são removidas.
 */
public final class SimuladorLatencia {

    static final String PREFIXO = "sim";

    private SimuladorLatencia() {
    }

    /**
     * Roda o simulador.
     *
     * @param args parâmetros {@code chave=valor} ({@link ConfiguracaoSimulador})
     */
    public static void main(String[] args) {
        String apiPadrao = ConfiguracaoMassa.variavel("API_URL",
                "http://localhost:" + ConfiguracaoMassa.variavel("API_PORT", "8080"));
        ConfiguracaoSimulador cfg = ConfiguracaoSimulador.deArgumentos(args, apiPadrao);
        ConfiguracaoMassa neo4j = ConfiguracaoMassa.carregarSoNeo4j();

        Instant base = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        DadosMassa dados = GeradorMassa.gerar(cfg.semente(), base, cfg.contas(), PREFIXO);

        try (GrafoSimulador grafo = new GrafoSimulador(neo4j.neo4jUri(), neo4j.neo4jUsuario(), neo4j.neo4jSenha());
             ClienteAvaliacao api = new ClienteAvaliacao(cfg.api())) {
            if (cfg.carregar()) {
                log("Carregando a massa no Neo4j: %d contas, %d transações...",
                        dados.contas().size(), dados.transacoes().size());
                long inicio = System.nanoTime();
                CargaDemo.carregarSoNeo4j(neo4j, dados);
                log("Massa carregada em %.1f s.", (System.nanoTime() - inicio) / 1e9);
            }
            long antigas = grafo.removerSimuladas();
            if (antigas > 0) {
                log("Removidas %d transações simuladas de execuções anteriores.", antigas);
            }
            Map<String, Long> tamanho = grafo.tamanho();
            log("Grafo: %s", tamanho);

            GeradorTransacoes gerador = new GeradorTransacoes(dados, cfg.mix(), cfg.semente());
            ExecutorCarga executor = new ExecutorCarga(api);
            try {
                aquecer(cfg, grafo, gerador, executor, api);

                List<ResultadoFase> fases = new ArrayList<>();
                for (int taxa : cfg.taxas()) {
                    int quantidade = (int) Math.max(1, taxa * cfg.duracao().toSeconds());
                    List<TransacaoSimulada> lote = preparar(grafo, gerador, quantidade, Duration.ofNanos(1_000_000_000L / taxa));
                    log("Fase taxa-%d: %d requisições a %d req/s...", taxa, quantidade, taxa);
                    fases.add(registrar(executor.taxaFixa("taxa-" + taxa, lote, taxa)));
                }
                for (int clientes : cfg.clientes()) {
                    List<TransacaoSimulada> lote = preparar(grafo, gerador, cfg.requisicoesConcorrencia(), Duration.ofMillis(1));
                    log("Fase clientes-%d: %d requisições com %d cliente(s)...", clientes, lote.size(), clientes);
                    fases.add(registrar(executor.concorrenciaFixa("clientes-" + clientes, lote, clientes)));
                }

                gravarRelatorio(cfg, tamanho, fases, api);
            } finally {
                if (!cfg.manter()) {
                    log("Removidas %d transações simuladas.", grafo.removerSimuladas());
                }
            }
        }
    }

    private static void aquecer(ConfiguracaoSimulador cfg, GrafoSimulador grafo, GeradorTransacoes gerador,
                                ExecutorCarga executor, ClienteAvaliacao api) {
        int quantidade = Math.max(cfg.aquecimento(), 1);
        log("Aquecimento: %d requisições (descartadas) em %s...", quantidade, api.endpoint());
        ResultadoFase aquecimento = executor.concorrenciaFixa("aquecimento",
                preparar(grafo, gerador, quantidade, Duration.ofMillis(1)), 4);
        long sucessos = aquecimento.amostras().stream().filter(Amostra::sucesso).count();
        if (sucessos == 0) {
            String erro = aquecimento.amostras().isEmpty() ? "sem amostras" : aquecimento.amostras().get(0).erro();
            throw new IllegalStateException("A API não respondeu com sucesso em " + api.endpoint()
                    + " (" + erro + "). Ela está rodando e apontando para o mesmo Neo4j?");
        }
        boolean semServerTiming = aquecimento.amostras().stream()
                .filter(Amostra::sucesso).allMatch(a -> Double.isNaN(a.motorMs()));
        if (semServerTiming) {
            log("Aviso: a API não devolveu o cabeçalho Server-Timing; as colunas de tempo do motor ficarão vazias.");
        }
    }

    /** Gera as transações da fase, com momentos espaçados por {@code intervalo}, e grava no grafo. */
    private static List<TransacaoSimulada> preparar(GrafoSimulador grafo, GeradorTransacoes gerador, int quantidade,
                                                    Duration intervalo) {
        Instant inicio = Instant.now();
        List<TransacaoSimulada> lote = new ArrayList<>(quantidade);
        for (int k = 0; k < quantidade; k++) {
            lote.add(gerador.proxima(inicio.plus(intervalo.multipliedBy(k))));
        }
        grafo.gravar(lote);
        return lote;
    }

    private static ResultadoFase registrar(ResultadoFase fase) {
        long erros = fase.amostras().stream().filter(a -> !a.sucesso()).count();
        Estatisticas lat = Estatisticas.de(fase.amostras().stream()
                .filter(Amostra::sucesso).map(Amostra::latenciaMs).toList());
        log("  %s: p50 %s ms, p95 %s ms, p99 %s ms, %d erro(s), %.1f req/s", fase.nome(),
                Relatorio.fmt(lat.percentil(50)), Relatorio.fmt(lat.percentil(95)), Relatorio.fmt(lat.percentil(99)),
                erros, fase.throughput());
        return fase;
    }

    private static void gravarRelatorio(ConfiguracaoSimulador cfg, Map<String, Long> tamanho, List<ResultadoFase> fases,
                                        ClienteAvaliacao api) {
        Relatorio relatorio = new Relatorio(cfg.limiteMs());
        Runtime rt = Runtime.getRuntime();
        String resumo = "# Resumo do simulador de latência\n\n"
                + "- Data: " + DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.now().atZone(ZoneId.systemDefault())
                        .truncatedTo(ChronoUnit.SECONDS)) + "\n"
                + "- Endpoint: `" + api.endpoint() + "`\n"
                + "- Máquina do simulador: " + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + ", " + rt.availableProcessors() + " CPUs lógicas, JDK " + System.getProperty("java.version") + "\n"
                + "- Grafo durante a medição (antes das transações de cada fase): " + tamanho + "\n"
                + "- Parâmetros: contas=" + cfg.contas() + ", semente=" + cfg.semente() + ", mix=" + cfg.mix()
                + ", aquecimento=" + cfg.aquecimento() + ", taxas=" + cfg.taxas() + " por " + cfg.duracao().toSeconds()
                + " s, clientes=" + cfg.clientes() + " com " + cfg.requisicoesConcorrencia() + " requisições"
                + ", limite=" + Relatorio.fmt(cfg.limiteMs()) + " ms\n\n"
                + "Latência = do instante agendado até a resposta, vista pelo cliente (só requisições com HTTP 200). "
                + "Motor e gravação vêm do cabeçalho `Server-Timing` da API. "
                + "\"Tempo esgotado\" = avaliações com `completa=false` (`TEMPO_ESGOTADO`).\n\n"
                + "## Por fase\n\n" + relatorio.tabelaFases(fases)
                + "\n## Por perfil de transação (todas as fases)\n\n" + relatorio.tabelaPorTipo(fases)
                + "\n## Decisões (todas as fases)\n\n" + relatorio.tabelaDecisoes(fases);
        Relatorio.escrever(cfg.saida().resolve("resumo.md"), resumo);
        relatorio.gravarCsv(cfg.saida().resolve("amostras.csv"), fases);
        System.out.println();
        System.out.println(resumo);
        log("Relatório em %s (resumo.md e amostras.csv).", cfg.saida().toAbsolutePath());
    }

    private static void log(String formato, Object... args) {
        System.out.printf("[simulador] " + formato + "%n", args);
    }
}
