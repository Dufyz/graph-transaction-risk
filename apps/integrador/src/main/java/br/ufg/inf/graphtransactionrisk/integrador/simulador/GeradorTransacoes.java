package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Uso;
import br.ufg.inf.graphtransactionrisk.integrador.massa.GeradorMassa;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

/**
 * Gera transações sobre uma massa já carregada no Neo4j ({@link GeradorMassa}), no perfil sorteado
 * pelo {@link MixTransacoes}. Determinístico para a mesma semente, exceto pelos UUIDs das
 * transações, que são aleatórios para que execuções seguidas não colidam.
 */
public final class GeradorTransacoes {

    /** Limite de {@code VALOR_ALTO} no catálogo de regras: R$ 5.000,00. */
    static final BigDecimal LIMITE_VALOR_ALTO = new BigDecimal("5000.00");

    private static final String[] CANAIS = {"app", "web"};

    private final Random rnd;
    private final MixTransacoes mix;
    private final List<String> normais;
    private final List<String> compartilhado;
    private final List<List<String>> ciclos;
    private final Map<String, String> dispositivoDe = new HashMap<>();

    /**
     * Gerador sobre os anéis da massa (contas normais, dispositivo compartilhado e ciclos).
     *
     * @param dados   massa já carregada no Neo4j
     * @param mix     proporção dos perfis
     * @param semente semente do sorteio
     * @throws IllegalArgumentException se a massa tiver menos de duas contas normais
     */
    public GeradorTransacoes(DadosMassa dados, MixTransacoes mix, long semente) {
        this.rnd = new Random(semente);
        this.mix = Objects.requireNonNull(mix, "mix");
        this.normais = anel(dados, GeradorMassa.ANEL_NORMAIS);
        this.compartilhado = anel(dados, GeradorMassa.ANEL_DISPOSITIVO_COMPARTILHADO);
        this.ciclos = List.of(anel(dados, GeradorMassa.ANEL_CICLO_3), anel(dados, GeradorMassa.ANEL_CICLO_5));
        for (Uso uso : dados.usos()) {
            dispositivoDe.putIfAbsent(uso.contaChave(), uso.dispositivoChave());
        }
        if (normais.size() < 2) {
            throw new IllegalArgumentException("a massa precisa de pelo menos duas contas normais");
        }
    }

    /**
     * Próxima transação, no perfil sorteado, com o momento informado.
     *
     * @param momento momento da transação
     * @return a transação, com UUID aleatório
     */
    public TransacaoSimulada proxima(Instant momento) {
        return gerar(mix.sortear(rnd), momento);
    }

    TransacaoSimulada gerar(TipoTransacao tipo, Instant momento) {
        return switch (tipo) {
            case NORMAL -> {
                String[] par = duasNormais();
                yield nova(tipo, par[0], par[1], dispositivoDe.get(par[0]), valorNormal(), momento);
            }
            case VALOR_ALTO -> {
                String[] par = duasNormais();
                yield nova(tipo, par[0], par[1], dispositivoDe.get(par[0]), valorAlto(), momento);
            }
            case CICLO -> {
                // no anel A → B → … → A, uma nova transferência entre contas consecutivas fecha um
                // caminho de volta do destino até a origem pelas transferências já gravadas
                List<String> anel = ciclos.get(rnd.nextInt(ciclos.size()));
                int i = rnd.nextInt(anel.size());
                String origem = anel.get(i);
                yield nova(tipo, origem, anel.get((i + 1) % anel.size()), dispositivoDe.get(origem),
                        valorNormal(), momento);
            }
            case DISPOSITIVO_COMPARTILHADO -> {
                String origem = compartilhado.get(rnd.nextInt(compartilhado.size()));
                yield nova(tipo, origem, normalDiferenteDe(origem), dispositivoDe.get(origem), valorNormal(), momento);
            }
            case DISPOSITIVO_NOVO -> {
                String[] par = duasNormais();
                String outra = normalDiferenteDe(par[0]);
                yield nova(tipo, par[0], par[1], dispositivoDe.get(outra), valorNormal(), momento);
            }
        };
    }

    private TransacaoSimulada nova(TipoTransacao tipo, String origem, String destino, String dispositivo,
                                   BigDecimal valor, Instant momento) {
        return new TransacaoSimulada(UUID.randomUUID(), tipo, DadosMassa.idCanonico(origem),
                DadosMassa.idCanonico(destino), DadosMassa.idCanonico(dispositivo), valor,
                CANAIS[rnd.nextInt(CANAIS.length)], momento);
    }

    private String[] duasNormais() {
        String origem = normais.get(rnd.nextInt(normais.size()));
        return new String[] {origem, normalDiferenteDe(origem)};
    }

    private String normalDiferenteDe(String conta) {
        while (true) {
            String outra = normais.get(rnd.nextInt(normais.size()));
            if (!outra.equals(conta)) {
                return outra;
            }
        }
    }

    /** R$ 20,00 a R$ 900,00. */
    private BigDecimal valorNormal() {
        return BigDecimal.valueOf(2_000 + rnd.nextInt(88_001), 2);
    }

    /** R$ 5.000,01 a R$ 20.000,00. */
    private BigDecimal valorAlto() {
        return BigDecimal.valueOf(500_001 + rnd.nextInt(1_500_000), 2);
    }

    private static List<String> anel(DadosMassa dados, String nome) {
        List<String> contas = dados.aneis().get(nome);
        if (contas == null || contas.isEmpty()) {
            throw new IllegalArgumentException("a massa não tem o cenário " + nome);
        }
        return contas;
    }
}
