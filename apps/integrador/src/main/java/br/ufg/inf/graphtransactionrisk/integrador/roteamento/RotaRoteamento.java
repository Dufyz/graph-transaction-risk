package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.EncaminhadorDlq;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.PoliticaRetry;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutor;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApi;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.apache.camel.Exchange;
import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.ChoiceDefinition;

/**
 * Rotas do integrador.
 *
 * <ul>
 *   <li>{@value #ID_ENTRADA}: consome {@value EscutaRedis#DESTINO} (corpo String JSON bruto e header
 *       {@value EscutaRedis#HEADER_CANAL}), valida o envelope ({@link ValidadorEnvelope}) e faz o
 *       Content-Based Router pelo canal: {@code spd.pg.events} segue para {@value #DESTINO_PG},
 *       {@code spd.neo.events} para {@value #DESTINO_NEO}; outros canais são só registrados.</li>
 *   <li>{@value #ID_PG_PARA_NEO} (desktop → Neo4j): receptor idempotente ({@link VerificadorDuplicata})
 *       → Message Router por {@code entityType} → tradutor da entidade → {@link AplicadorEscrita}
 *       (Neo4j) → {@link RegistradorProcessado}.</li>
 *   <li>{@value #ID_NEO_PARA_PG} (API → PostgreSQL, docs/sincronizacao-api-postgres.md): receptor
 *       idempotente → Message Router por {@code entityType} → tradutor da API
 *       ({@link ProcessadorTraducaoApi}) → {@link AplicadorEscritaNegocio} (PostgreSQL por JDBC) →
 *       {@link CompletadorPgId} ({@code pgId} no nó do Neo4j) → {@link RegistradorProcessado}.</li>
 * </ul>
 * Nas duas rotas, {@code entityType} sem tradutor é evento inválido. {@code RiskDecision} tem
 * tradutor nos dois sentidos: {@code transaction.reviewed} (desktop → Neo4j, decisão do analista) e
 * {@code transaction.decided} (API → PostgreSQL).
 *
 * <p>Idempotência: o {@code eventId} é consultado em {@code processed_event} logo no
 * início de {@value #ID_PG_PARA_NEO} e de {@value #ID_NEO_PARA_PG}; se já estiver lá, a troca termina
 * com {@code resultado} = {@code DUPLICADO}, sem tradução nem escrita. O registro só acontece como
 * último passo, depois de a escrita terminar sem erro ({@code APLICADO} ou {@code OBSOLETO}). Vale
 * para {@code spd.pg.events} e {@code spd.neo.events}; outros canais não são tratados nem registrados.
 *
 * <p>Falhas (docs/tratamento-falhas.md). As {@code onException} são globais deste
 * builder, então valem para todas as rotas dele (inclusive as que vierem depois):
 * <ul>
 *   <li>{@link EventoInvalidoException} (JSON, envelope, tipo ou dados inválidos): sem retry; vai
 *       direto para a dead-letter com status {@code INVALIDO}.</li>
 *   <li>Qualquer outra exceção (Neo4j ou PostgreSQL fora do ar...): retry com backoff exponencial
 *       ({@link ConfiguracaoFalhas}, decidido pela {@link PoliticaRetry}); esgotadas as tentativas,
 *       vai para a dead-letter com status {@code PENDENTE}, para o {@code Reprocessador}.</li>
 * </ul>
 * Nos dois casos o {@link EncaminhadorDlq} grava o evento em {@code integracao.dead_letter} e
 * publica o envelope em {@code spd.dlq}; a exceção é tratada ({@code handled(true)}) e nenhuma
 * falha derruba a rota nem a escuta.
 *
 * <p>O retry do Camel reexecuta só o processador que falhou, não a rota inteira. Isso é seguro aqui:
 * nenhum processador altera a troca antes de lançar; a tradução só cria mapeamentos
 * ({@code resolverOuCriar}, idempotente); o {@link AplicadorEscrita} roda dentro de
 * {@code aplicarSeMaisRecente}, que faz rollback se a escrita no Neo4j falhar ({@code last_occurred_at}
 * não avança); o {@link AplicadorEscritaNegocio} grava numa transação JDBC desfeita em qualquer erro
 * (pai ainda não sincronizado inclusive); o {@link CompletadorPgId} é idempotente; e o
 * {@link RegistradorProcessado} é o último passo, então o evento só é registrado depois de uma
 * escrita bem-sucedida. Exceções {@code SemRetry} (violação de restrição no PostgreSQL, regra de
 * risco fora do catálogo) não são repetidas pela rota. O retry acontece na thread de entrega da
 * {@code EscutaRedis} e a bloqueia enquanto espera (por isso os atrasos padrão são curtos).
 */
public class RotaRoteamento extends RouteBuilder {

    /** Id da rota de entrada: validação do envelope e roteamento pelo canal. */
    public static final String ID_ENTRADA = "crud-entrada";
    /** Id da rota desktop → Neo4j ({@code spd.pg.events}). */
    public static final String ID_PG_PARA_NEO = "pg-para-neo";
    /** Endpoint da rota {@value #ID_PG_PARA_NEO}. */
    public static final String DESTINO_PG = "direct:pg-para-neo";
    /** Id da rota API → PostgreSQL ({@code spd.neo.events}). */
    public static final String ID_NEO_PARA_PG = "neo-para-pg";
    /** Endpoint da rota {@value #ID_NEO_PARA_PG}. */
    public static final String DESTINO_NEO = "direct:neo-para-pg";

    private static final System.Logger LOG = System.getLogger(RotaRoteamento.class.getName());

    private final List<Tradutor<?>> tradutores;
    private final MapeadorIds ids;
    private final EscritorNeo4j escritor;
    private final RepositorioEventosProcessados processados;
    private final ConfiguracaoFalhas falhas;
    private final EncaminhadorDlq dlq;
    private final DependenciasApi api;

    /**
     * O que a rota {@value #ID_NEO_PARA_PG} usa: os tradutores da API (um por {@code entityType}) e o
     * escritor do esquema de negócio do PostgreSQL.
     *
     * @param tradutores tradutores da API, no máximo um por {@code entityType}
     * @param escritor   escritor do esquema de negócio
     */
    public record DependenciasApi(List<TradutorApi<?>> tradutores, EscritorNegocio escritor) {

        /**
         * Copia a lista de tradutores.
         *
         * @throws IllegalArgumentException se dois tradutores tratarem o mesmo {@code entityType}
         */
        public DependenciasApi {
            tradutores = List.copyOf(tradutores);
            Objects.requireNonNull(escritor, "escritor");
            Set<String> entidades = new HashSet<>();
            for (TradutorApi<?> t : tradutores) {
                if (!entidades.add(t.entityType())) {
                    throw new IllegalArgumentException("Dois tradutores da API para " + t.entityType());
                }
            }
        }

        /**
         * Sem tradutores: todo evento de {@code spd.neo.events} é inválido. Para testes do outro sentido.
         *
         * @return dependências sem tradutores, com um escritor que sempre falha
         */
        public static DependenciasApi nenhuma() {
            return new DependenciasApi(List.of(), escrita -> {
                throw new IllegalStateException("Sem escritor de negócio");
            });
        }
    }

    /**
     * Só o sentido desktop → Neo4j: {@code spd.neo.events} sem tradutores ({@link DependenciasApi#nenhuma()}).
     * Mantido para os testes desse sentido.
     *
     * @param tradutores  tradutores do desktop, um por {@code entityType}
     * @param ids         mapeamento {@code pgId} → UUID e controle de ordem
     * @param escritor    escritor do Neo4j
     * @param processados eventos já tratados (receptor idempotente)
     * @param falhas      parâmetros do retry
     * @param dlq         destino dos eventos que falharam
     */
    public RotaRoteamento(List<Tradutor<?>> tradutores, MapeadorIds ids, EscritorNeo4j escritor,
                          RepositorioEventosProcessados processados, ConfiguracaoFalhas falhas,
                          EncaminhadorDlq dlq) {
        this(tradutores, ids, escritor, processados, falhas, dlq, DependenciasApi.nenhuma());
    }

    /**
     * Monta as rotas dos dois sentidos. As rotas só são criadas quando o Camel chama
     * {@link #configure()}.
     *
     * @param tradutores  tradutores do desktop, um por {@code entityType}
     * @param ids         mapeamento {@code pgId} → UUID e controle de ordem
     * @param escritor    Neo4j: escritas do desktop e {@code pgId} dos nós criados pela API
     * @param processados eventos já tratados (receptor idempotente)
     * @param falhas      parâmetros do retry (lidos de {@link ConfiguracaoFalhas#deAmbiente} pelo
     *                    {@code IntegradorMain})
     * @param dlq         destino dos eventos que falharam
     * @param api         tradutores da API e escritor do PostgreSQL ({@value #ID_NEO_PARA_PG})
     * @throws IllegalArgumentException se dois tradutores do desktop tratarem o mesmo {@code entityType}
     */
    public RotaRoteamento(List<Tradutor<?>> tradutores, MapeadorIds ids, EscritorNeo4j escritor,
                          RepositorioEventosProcessados processados, ConfiguracaoFalhas falhas,
                          EncaminhadorDlq dlq, DependenciasApi api) {
        this.tradutores = List.copyOf(tradutores);
        this.ids = Objects.requireNonNull(ids, "ids");
        this.escritor = Objects.requireNonNull(escritor, "escritor");
        this.processados = Objects.requireNonNull(processados, "processados");
        this.falhas = Objects.requireNonNull(falhas, "falhas");
        this.dlq = Objects.requireNonNull(dlq, "dlq");
        this.api = Objects.requireNonNull(api, "api");
        Set<String> entidades = new HashSet<>();
        for (Tradutor<?> t : this.tradutores) {
            if (!entidades.add(t.entityType())) {
                throw new IllegalArgumentException("Dois tradutores para " + t.entityType());
            }
        }
    }

    @Override
    public void configure() {
        // dado inválido: tentar de novo não adianta
        onException(EventoInvalidoException.class)
                .handled(true)
                .maximumRedeliveries(0)
                .process(troca -> registrarFalha(troca, "Evento inválido, sem retry"))
                .process(dlq);
        // falha transitória: retry com backoff; esgotado, dead-letter PENDENTE
        onException(Exception.class)
                .handled(true)
                .retryWhile(new PoliticaRetry(falhas.retryMax()))
                .redeliveryDelay(falhas.atrasoInicialMs())
                .useExponentialBackOff()
                .backOffMultiplier(falhas.multiplicador())
                .maximumRedeliveryDelay(falhas.atrasoMaximoMs())
                .retryAttemptedLogLevel(LoggingLevel.DEBUG)
                .onRedelivery(RotaRoteamento::registrarRetentativa)
                .process(troca -> registrarFalha(troca, "Falha ao processar evento; tentativas esgotadas"))
                .process(dlq);

        // o receptor idempotente fica no início de pg-para-neo e de neo-para-pg: depois da
        // validação e só para os dois canais tratados
        from(EscutaRedis.DESTINO)
                .routeId(ID_ENTRADA)
                .process(new ValidadorEnvelope())
                .choice()
                    .when(header(EscutaRedis.HEADER_CANAL).isEqualTo(Canais.PG_EVENTS))
                        .to(DESTINO_PG)
                    .when(header(EscutaRedis.HEADER_CANAL).isEqualTo(Canais.NEO_EVENTS))
                        .to(DESTINO_NEO)
                    .otherwise()
                        .process(RotaRoteamento::semTratamento)
                .end();

        ChoiceDefinition porEntidade = from(DESTINO_PG)
                .routeId(ID_PG_PARA_NEO)
                .process(new VerificadorDuplicata(processados)) // duplicata: encerra aqui (DUPLICADO)
                .choice();
        for (Tradutor<?> tradutor : tradutores) {
            porEntidade.when(header(ValidadorEnvelope.HEADER_ENTITY_TYPE).isEqualTo(tradutor.entityType()))
                    .process(new ProcessadorTraducao<>(tradutor, ids));
        }
        porEntidade.otherwise()
                .process(RotaRoteamento::entidadeDesconhecida)
                .end()
                .process(new AplicadorEscrita(ids, escritor))
                // último passo: uma exceção antes dele cai na onException (retry/DLQ) e o evento não é registrado
                .process(new RegistradorProcessado(processados));

        ChoiceDefinition porEntidadeApi = from(DESTINO_NEO)
                .routeId(ID_NEO_PARA_PG)
                .process(new VerificadorDuplicata(processados)) // duplicata: encerra aqui (DUPLICADO)
                .choice();
        for (TradutorApi<?> tradutor : api.tradutores()) {
            porEntidadeApi.when(header(ValidadorEnvelope.HEADER_ENTITY_TYPE).isEqualTo(tradutor.entityType()))
                    .process(new ProcessadorTraducaoApi<>(tradutor));
        }
        porEntidadeApi.otherwise()
                .process(RotaRoteamento::entidadeDesconhecida)
                .end()
                .process(new AplicadorEscritaNegocio(api.escritor()))
                // também em OBSOLETO: completa o pgId de um evento cujo SET falhou depois do commit
                .process(new CompletadorPgId(escritor))
                .process(new RegistradorProcessado(processados));
    }

    static void semTratamento(Exchange troca) {
        LOG.log(System.Logger.Level.INFO, "Evento {0} ({1}) do canal {2} sem tratamento nesta versão",
                troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID),
                troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_TYPE),
                troca.getMessage().getHeader(EscutaRedis.HEADER_CANAL));
    }

    static void entidadeDesconhecida(Exchange troca) {
        throw new EventoInvalidoException("entityType "
                + troca.getMessage().getHeader(ValidadorEnvelope.HEADER_ENTITY_TYPE)
                + " sem tradutor (eventType " + troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_TYPE) + ")",
                troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON, String.class));
    }

    static void registrarRetentativa(Exchange troca) {
        EncaminhadorDlq.anotarRetentativa(troca);
        Exception erro = troca.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class);
        LOG.log(System.Logger.Level.INFO, "Retentativa {0} do evento {1} (canal={2}) após: {3}",
                troca.getMessage().getHeader(Exchange.REDELIVERY_COUNTER),
                troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID),
                troca.getMessage().getHeader(EscutaRedis.HEADER_CANAL), erro);
    }

    /**
     * Registra a falha (WARNING) antes do {@link EncaminhadorDlq}, que diz se o evento foi gravado e
     * publicado na DLQ. No reenvio do {@code Reprocessador} (header {@value EncaminhadorDlq#HEADER_DLQ_ID})
     * não registra nada: nada vai para a DLQ, e o reprocessador registra o resultado.
     */
    static void registrarFalha(Exchange troca, String titulo) {
        if (troca.getMessage().getHeader(EncaminhadorDlq.HEADER_DLQ_ID) != null) {
            return;
        }
        Exception erro = troca.getProperty(Exchange.EXCEPTION_CAUGHT, Exception.class);
        Object eventId = troca.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID);
        LOG.log(System.Logger.Level.WARNING, "{0} (eventId={1}, canal={2}): {3}",
                titulo, eventId == null ? "desconhecido" : eventId,
                troca.getMessage().getHeader(EscutaRedis.HEADER_CANAL), erro);
    }
}
