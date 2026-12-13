package br.ufg.inf.graphtransactionrisk.integrador.massa;

import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Cliente;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Conta;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Dispositivo;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Regra;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Transacao;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Uso;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Gera a massa de dados de demonstração: contas normais e cenários de fraude injetados
 * (dispositivo compartilhado, ciclos de transferência e conta-laranja).
 *
 * <p>É determinístico: a mesma semente e o mesmo instante-base produzem exatamente os mesmos dados.
 * Os instantes são relativos ao {@code base} (normalmente "agora"), para que as janelas das regras
 * e das consultas de investigação (1 hora, 24 horas, 7 dias) encontrem os dados.
 *
 * <p>O tamanho e o prefixo podem ser ajustados ({@link #gerar(long, Instant, int, String)}): o
 * simulador de latência usa uma massa maior, com prefixo próprio, para não se misturar com a carga
 * de demonstração. Com os valores padrão, a saída é exatamente a da demonstração.
 *
 * <p>Pesos e limiares seguem docs/regras-risco.md.
 */
public final class GeradorMassa {

    /** Semente da carga de demonstração. */
    public static final long SEMENTE_PADRAO = 42L;
    /** Contas normais da carga de demonstração (além das contas dos cenários de fraude). */
    public static final int CONTAS_NORMAIS = 40;
    /** Prefixo dos dados de demonstração (documento {@code demo-}, conta {@code DEMO-}, fingerprint {@code demo-}). */
    public static final String PREFIXO_DEMO = "demo";

    /** Chave de {@link DadosMassa#aneis()} com as contas normais. */
    public static final String ANEL_NORMAIS = "normais";
    /** Contas que usam o mesmo dispositivo. */
    public static final String ANEL_DISPOSITIVO_COMPARTILHADO = "dispositivo-compartilhado";
    /** Contas do ciclo de 3 contas. */
    public static final String ANEL_CICLO_3 = "ciclo-3";
    /** Contas do ciclo de 5 contas. */
    public static final String ANEL_CICLO_5 = "ciclo-5";
    /** Ordem das contas: conta-laranja, conta final, depois as 6 contas de origem. */
    public static final String ANEL_CONTA_LARANJA = "conta-laranja";

    static final List<Regra> REGRAS = List.of(
            new Regra("VELOCIDADE", "Conta de origem enviou 5 ou mais transações na última hora", 25),
            new Regra("VALOR_ALTO", "Valor maior ou igual a R$ 5.000,00", 30),
            new Regra("DISPOSITIVO_NOVO",
                    "Conta nunca usou o dispositivo ou o primeiro uso foi há menos de 24 horas", 20),
            new Regra("DISPOSITIVO_COMPARTILHADO", "Dispositivo usado por 2 ou mais outras contas", 25),
            new Regra("CICLO", "Transação fecha um ciclo de transferências de 3 a 5 contas em 7 dias", 40));

    private static final int LIMITE_REVISAR = 40;
    private static final int LIMITE_BLOQUEAR = 70;
    private static final int SCORE_MAXIMO = 100;

    private static final String[] PRENOMES = {"Ana", "Bruno", "Carla", "Diego", "Elisa", "Fábio", "Gabriela",
        "Heitor", "Isabela", "João", "Karina", "Lucas"};
    private static final String[] SOBRENOMES = {"Silva", "Souza", "Oliveira", "Santos", "Pereira", "Lima",
        "Costa", "Rodrigues", "Almeida", "Nascimento", "Ribeiro", "Carvalho"};
    private static final String[] RUAS = {"Rua das Flores", "Avenida Goiás", "Rua 10", "Avenida Anhanguera",
        "Rua T-37", "Alameda dos Buritis"};
    private static final String[][] CIDADES = {{"Goiânia", "GO"}, {"Anápolis", "GO"},
        {"Aparecida de Goiânia", "GO"}, {"Brasília", "DF"}};
    private static final String[] SISTEMAS = {"Android", "iOS", "Windows", "Linux"};
    private static final String[] CANAIS = {"app", "web", "caixa eletrônico", "agência"};

    private GeradorMassa() {
    }

    /**
     * Massa de demonstração: {@value #CONTAS_NORMAIS} contas normais e prefixo {@value #PREFIXO_DEMO}.
     *
     * @param semente semente do gerador pseudoaleatório
     * @param base    instante de referência (normalmente "agora"); as datas geradas são relativas a ele
     * @return a massa
     */
    public static DadosMassa gerar(long semente, Instant base) {
        return gerar(semente, base, CONTAS_NORMAIS, PREFIXO_DEMO);
    }

    /**
     * Gera a massa com {@code contasNormais} contas normais (além das contas dos cenários de fraude)
     * e com o {@code prefixo} nos documentos, números de conta, fingerprints e chaves. Um prefixo
     * diferente de {@link #PREFIXO_DEMO} gera também IDs canônicos diferentes, então as duas massas
     * podem coexistir no mesmo banco.
     *
     * @param semente       semente do gerador pseudoaleatório
     * @param base          instante de referência; as datas geradas são relativas a ele
     * @param contasNormais pelo menos 10 (os cenários usam contas normais como destino)
     * @param prefixo       de 1 a 8 letras minúsculas (cabe nas colunas de documento e de número de conta)
     * @return a massa
     * @throws IllegalArgumentException se {@code contasNormais} ou {@code prefixo} estiverem fora da faixa
     */
    public static DadosMassa gerar(long semente, Instant base, int contasNormais, String prefixo) {
        if (contasNormais < 10) {
            throw new IllegalArgumentException("contasNormais deve ser pelo menos 10");
        }
        if (prefixo == null || !prefixo.matches("[a-z]{1,8}")) {
            throw new IllegalArgumentException("prefixo deve ter de 1 a 8 letras minúsculas");
        }
        return new Construtor(semente, base, contasNormais, prefixo).construir();
    }

    private static final class Construtor {

        private final Random rnd;
        private final Instant base;
        private final int contasNormais;
        private final String prefixo;
        private final List<Cliente> clientes = new ArrayList<>();
        private final List<Conta> contas = new ArrayList<>();
        private final List<Dispositivo> dispositivos = new ArrayList<>();
        private final List<Uso> usos = new ArrayList<>();
        private final List<Transacao> transacoes = new ArrayList<>();
        private final Map<String, List<String>> aneis = new LinkedHashMap<>();
        private final Map<String, String> dispositivoDe = new HashMap<>();
        private final Map<String, Integer> pesos = new HashMap<>();
        private int[] origensNaConta;
        private int seqCliente = 1;
        private int seqDispositivo = 1;
        private int seqTransacao = 1;

        Construtor(long semente, Instant base, int contasNormais, String prefixo) {
            this.rnd = new Random(semente);
            this.base = base;
            this.contasNormais = contasNormais;
            this.prefixo = prefixo;
            REGRAS.forEach(r -> pesos.put(r.codigo(), r.peso()));
        }

        DadosMassa construir() {
            List<String> normais = new ArrayList<>();
            for (int i = 0; i < contasNormais; i++) {
                normais.add(novaConta(null, null));
            }
            origensNaConta = new int[normais.size()];
            aneis.put(ANEL_NORMAIS, List.copyOf(normais));
            transacoesNormais(normais);

            dispositivoCompartilhado(normais);
            ciclo3();
            ciclo5();
            contaLaranja();

            return new DadosMassa(REGRAS, List.copyOf(clientes), List.copyOf(contas),
                    List.copyOf(dispositivos), List.copyOf(usos), List.copyOf(transacoes), Map.copyOf(aneis));
        }

        /** Contas normais só enviam "para frente" (índice maior): sem ciclos, e com poucas origens por destino. */
        private void transacoesNormais(List<String> normais) {
            for (int i = 0; i < normais.size() - 1; i++) {
                int envios = 2 + rnd.nextInt(3);
                Set<Integer> destinos = new LinkedHashSet<>();
                for (int tentativa = 0; destinos.size() < envios && tentativa < 50; tentativa++) {
                    int j = i + 1 + rnd.nextInt(normais.size() - 1 - i);
                    if (origensNaConta[j] < 3 && destinos.add(j)) {
                        origensNaConta[j]++;
                    }
                }
                for (int j : destinos) {
                    tx(normais.get(i), normais.get(j), valorNormal(),
                            Duration.ofMinutes(60 + rnd.nextInt(9 * 24 * 60)));
                }
            }
        }

        /** Quatro contas usam o mesmo dispositivo. */
        private void dispositivoCompartilhado(List<String> normais) {
            String dispositivo = novoDispositivo(prefixo + "-dev-compartilhado-01", base.minus(Duration.ofDays(5)));
            List<String> grupo = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                grupo.add(novaConta(dispositivo, base.minus(Duration.ofDays(4))));
            }
            for (int i = 0; i < grupo.size(); i++) {
                String conta = grupo.get(i);
                tx(conta, destinoNormal(normais), valorNormal(), Duration.ofHours(24 + rnd.nextInt(48)),
                        "DISPOSITIVO_COMPARTILHADO");
                boolean ultima = i == grupo.size() - 1;
                if (ultima) {
                    tx(conta, destinoNormal(normais), "5200.00", Duration.ofHours(24 + rnd.nextInt(48)),
                            "DISPOSITIVO_COMPARTILHADO", "VALOR_ALTO");
                } else {
                    tx(conta, destinoNormal(normais), valorNormal(), Duration.ofHours(24 + rnd.nextInt(48)),
                            "DISPOSITIVO_COMPARTILHADO");
                }
            }
            aneis.put(ANEL_DISPOSITIVO_COMPARTILHADO, List.copyOf(grupo));
        }

        /** A → B → C → A, valores logo abaixo do limite de valor alto. */
        private void ciclo3() {
            List<String> c = novasContas(3);
            tx(c.get(0), c.get(1), "4900.00", Duration.ofHours(70));
            tx(c.get(1), c.get(2), "4850.00", Duration.ofHours(66));
            tx(c.get(2), c.get(0), "4800.00", Duration.ofHours(62), "CICLO");
            aneis.put(ANEL_CICLO_3, List.copyOf(c));
        }

        /** Ciclo de cinco contas com valores altos; a transação que fecha o ciclo é bloqueada. */
        private void ciclo5() {
            List<String> c = novasContas(5);
            String[] valores = {"9500.00", "9400.00", "9300.00", "9200.00", "9100.00"};
            for (int i = 0; i < 5; i++) {
                boolean fecha = i == 4;
                Duration atras = Duration.ofHours(48 - 4L * i);
                if (fecha) {
                    tx(c.get(i), c.get((i + 1) % 5), valores[i], atras, "VALOR_ALTO", "CICLO");
                } else {
                    tx(c.get(i), c.get((i + 1) % 5), valores[i], atras, "VALOR_ALTO");
                }
            }
            aneis.put(ANEL_CICLO_5, List.copyOf(c));
        }

        /**
         * Seis contas enviam para a conta-laranja, que repassa 92% do total para uma conta final.
         * A conta-laranja, a conta final e uma das origens compartilham um dispositivo.
         */
        private void contaLaranja() {
            String dispositivo = novoDispositivo(prefixo + "-dev-compartilhado-02", base.minus(Duration.ofDays(5)));
            Instant primeiroUsoRecente = base.minus(Duration.ofHours(30));
            String mula = novaConta(dispositivo, primeiroUsoRecente);
            String finalConta = novaConta(dispositivo, primeiroUsoRecente);
            List<String> origens = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                origens.add(novaConta(null, null));
            }
            origens.add(novaConta(dispositivo, base.minus(Duration.ofDays(4))));

            String[] entradas = {"1900.00", "2100.00", "1800.00", "2300.00", "1700.00", "1950.00"};
            for (int i = 0; i < origens.size(); i++) {
                Duration atras = Duration.ofHours(28 - i);
                if (i == origens.size() - 1) {
                    tx(origens.get(i), mula, entradas[i], atras, "DISPOSITIVO_COMPARTILHADO");
                } else {
                    tx(origens.get(i), mula, entradas[i], atras);
                }
            }
            for (int i = 0; i < 3; i++) {
                tx(mula, finalConta, "3600.00", Duration.ofHours(22 - i),
                        "DISPOSITIVO_NOVO", "DISPOSITIVO_COMPARTILHADO");
            }

            List<String> grupo = new ArrayList<>();
            grupo.add(mula);
            grupo.add(finalConta);
            grupo.addAll(origens);
            aneis.put(ANEL_CONTA_LARANJA, List.copyOf(grupo));
        }

        /** Chave estável; a demonstração mantém as chaves de sempre (e, portanto, os mesmos UUIDs). */
        private String chave(String local) {
            return PREFIXO_DEMO.equals(prefixo) ? local : prefixo + ":" + local;
        }

        private List<String> novasContas(int quantidade) {
            List<String> lista = new ArrayList<>();
            for (int i = 0; i < quantidade; i++) {
                lista.add(novaConta(null, null));
            }
            return lista;
        }

        /** Cria cliente + conta e vincula a um dispositivo (próprio, se {@code compartilhado} for nulo). */
        private String novaConta(String compartilhado, Instant primeiroUsoCompartilhado) {
            int n = seqCliente++;
            String clienteChave = chave(String.format("cliente:%03d", n));
            String contaChave = chave(String.format("conta:%03d", n));
            String[] cidade = CIDADES[rnd.nextInt(CIDADES.length)];

            clientes.add(new Cliente(clienteChave, nomeCompleto(), String.format("%s-%04d", prefixo, n),
                    base.minus(Duration.ofDays(90 + rnd.nextInt(300))),
                    RUAS[rnd.nextInt(RUAS.length)], String.valueOf(1 + rnd.nextInt(2000)),
                    cidade[0], cidade[1], String.format("%05d-%03d", 70000 + rnd.nextInt(5000), rnd.nextInt(1000))));
            contas.add(new Conta(contaChave, clienteChave, String.format("%s-%04d", prefixo.toUpperCase(Locale.ROOT), n), "ATIVA",
                    base.minus(Duration.ofDays(30 + rnd.nextInt(60)))));

            String dispositivo;
            Instant primeiroUso;
            if (compartilhado == null) {
                primeiroUso = base.minus(Duration.ofDays(10 + rnd.nextInt(40)));
                dispositivo = novoDispositivo(String.format("%s-dev-%03d", prefixo, seqDispositivo++), primeiroUso);
            } else {
                dispositivo = compartilhado;
                primeiroUso = primeiroUsoCompartilhado;
            }
            usos.add(new Uso(contaChave, dispositivo, primeiroUso, base.minus(Duration.ofMinutes(rnd.nextInt(600)))));
            dispositivoDe.put(contaChave, dispositivo);
            return contaChave;
        }

        private String novoDispositivo(String fingerprint, Instant primeiraVez) {
            String chave = "dispositivo:" + fingerprint;
            dispositivos.add(new Dispositivo(chave, fingerprint, SISTEMAS[rnd.nextInt(SISTEMAS.length)], primeiraVez));
            return chave;
        }

        private String destinoNormal(List<String> normais) {
            for (int tentativa = 0; tentativa < 100; tentativa++) {
                int j = rnd.nextInt(normais.size());
                if (origensNaConta[j] < 3) {
                    origensNaConta[j]++;
                    return normais.get(j);
                }
            }
            throw new IllegalStateException("Sem conta normal disponível como destino");
        }

        private String valorNormal() {
            return BigDecimal.valueOf(2000 + rnd.nextInt(88001), 2).toPlainString();
        }

        private String nomeCompleto() {
            return PRENOMES[rnd.nextInt(PRENOMES.length)] + " " + SOBRENOMES[rnd.nextInt(SOBRENOMES.length)]
                    + " " + SOBRENOMES[rnd.nextInt(SOBRENOMES.length)];
        }

        /** Registra a transação já avaliada pelas regras informadas (score e decisão do catálogo). */
        private void tx(String origem, String destino, String valor, Duration atras, String... regras) {
            int score = Math.min(SCORE_MAXIMO, java.util.Arrays.stream(regras).mapToInt(pesos::get).sum());
            String decisao = score >= LIMITE_BLOQUEAR ? "BLOQUEAR" : score >= LIMITE_REVISAR ? "REVISAR" : "APROVAR";
            transacoes.add(new Transacao(chave(String.format("transacao:%04d", seqTransacao++)), origem, destino,
                    dispositivoDe.get(origem), new BigDecimal(valor), base.minus(atras),
                    CANAIS[rnd.nextInt(CANAIS.length)], List.of(regras), score, decisao));
        }
    }
}
