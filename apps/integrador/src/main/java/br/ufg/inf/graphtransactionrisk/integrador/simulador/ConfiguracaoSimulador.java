package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parâmetros do simulador, passados como {@code chave=valor} na linha de comando
 * (com o exec-maven-plugin: {@code -Dexec.args="contas=20000 taxas=20,100"}).
 *
 * @param api                    URL base da risk-api
 * @param contas                 contas normais da massa (além das contas dos cenários de fraude)
 * @param semente                semente da massa e das transações
 * @param carregar               recarregar a massa no Neo4j antes de medir (recomendado: as janelas das regras
 *                               são relativas ao momento da carga)
 * @param mix                    proporção dos perfis de transação
 * @param aquecimento            requisições de aquecimento, descartadas
 * @param taxas                  taxas das fases em laço aberto (req/s); vazio para pular
 * @param duracao                duração de cada fase em laço aberto
 * @param clientes               níveis de concorrência das fases em laço fechado; vazio para pular
 * @param requisicoesConcorrencia requisições de cada fase em laço fechado
 * @param limiteMs               tempo limite da avaliação, para comparação (o {@code risco.tempo-limite-ms} da API)
 * @param saida                  pasta do relatório e do CSV
 * @param manter                 manter as transações simuladas no grafo ao terminar
 */
public record ConfiguracaoSimulador(String api, int contas, long semente, boolean carregar, MixTransacoes mix,
                                    int aquecimento, List<Integer> taxas, Duration duracao, List<Integer> clientes,
                                    int requisicoesConcorrencia, double limiteMs, Path saida, boolean manter) {

    private static final Set<String> CHAVES = Set.of("api", "contas", "semente", "carregar", "mix", "aquecimento",
            "taxas", "duracao", "clientes", "requisicoesConcorrencia", "limiteMs", "saida", "manter");

    /**
     * Lê os argumentos {@code chave=valor}. A URL da API, se não for informada, vem de {@code API_URL}
     * (ambiente ou {@code .env}), ou é {@code http://localhost:<API_PORT ou 8080>}.
     *
     * @param args      argumentos {@code chave=valor}, separados por espaço
     * @param apiPadrao URL da API quando {@code api} não é informado
     * @return a configuração validada
     * @throws IllegalArgumentException se houver argumento sem {@code =}, chave desconhecida ou valor
     *                                  fora da faixa
     */
    public static ConfiguracaoSimulador deArgumentos(String[] args, String apiPadrao) {
        Map<String, String> v = new HashMap<>();
        for (String arg : args) {
            for (String parte : arg.trim().split("\\s+")) {
                if (parte.isEmpty()) {
                    continue;
                }
                int igual = parte.indexOf('=');
                if (igual <= 0) {
                    throw new IllegalArgumentException("argumento sem '=': " + parte + " (use chave=valor)");
                }
                String chave = parte.substring(0, igual);
                if (!CHAVES.contains(chave)) {
                    throw new IllegalArgumentException("parâmetro desconhecido: " + chave + "; válidos: " + CHAVES);
                }
                v.put(chave, parte.substring(igual + 1));
            }
        }
        ConfiguracaoSimulador c = new ConfiguracaoSimulador(
                v.getOrDefault("api", apiPadrao),
                Integer.parseInt(v.getOrDefault("contas", "10000")),
                Long.parseLong(v.getOrDefault("semente", "42")),
                Boolean.parseBoolean(v.getOrDefault("carregar", "true")),
                v.containsKey("mix") ? MixTransacoes.deTexto(v.get("mix")) : MixTransacoes.PADRAO,
                Integer.parseInt(v.getOrDefault("aquecimento", "500")),
                inteiros(v.getOrDefault("taxas", "10,50,100")),
                Duration.ofSeconds(Long.parseLong(v.getOrDefault("duracao", "60"))),
                inteiros(v.getOrDefault("clientes", "1,10,50")),
                Integer.parseInt(v.getOrDefault("requisicoesConcorrencia", "2000")),
                Double.parseDouble(v.getOrDefault("limiteMs", "300")),
                Path.of(v.getOrDefault("saida", "target/simulador")),
                Boolean.parseBoolean(v.getOrDefault("manter", "false")));
        c.validar();
        return c;
    }

    private void validar() {
        if (contas < 10) {
            throw new IllegalArgumentException("contas deve ser pelo menos 10");
        }
        if (aquecimento < 0 || requisicoesConcorrencia <= 0 || limiteMs <= 0) {
            throw new IllegalArgumentException("aquecimento, requisicoesConcorrencia e limiteMs devem ser positivos");
        }
        if (duracao.isNegative() || duracao.isZero()) {
            throw new IllegalArgumentException("duracao deve ser positiva (em segundos)");
        }
        if (taxas.stream().anyMatch(t -> t <= 0) || clientes.stream().anyMatch(n -> n <= 0)) {
            throw new IllegalArgumentException("taxas e clientes devem ser positivos");
        }
        if (taxas.isEmpty() && clientes.isEmpty()) {
            throw new IllegalArgumentException("informe ao menos uma taxa ou um nível de clientes");
        }
    }

    private static List<Integer> inteiros(String lista) {
        if (lista.isBlank() || lista.equals("-")) {
            return List.of();
        }
        return Arrays.stream(lista.split(",")).map(String::strip).map(Integer::parseInt).toList();
    }
}
