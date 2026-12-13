package br.ufg.inf.graphtransactionrisk.integrador;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.EncaminhadorDlq;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.PublicadorDlqRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.RepositorioDeadLetterJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocioJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import io.lettuce.core.RedisURI;
import java.time.Duration;
import java.util.List;
import org.apache.camel.CamelContext;
import org.apache.camel.RoutesBuilder;
import org.apache.camel.impl.DefaultCamelContext;

/**
 * Ponto de partida do integrador: confere PostgreSQL e Neo4j, sobe o Camel com a
 * {@link RotaRoteamento} e assina os canais de eventos do Redis ({@code REDIS_URI}, padrão
 * {@value #URI_PADRAO}): {@code spd.pg.events} (desktop → Neo4j) e {@code spd.neo.events}
 * (API → PostgreSQL, docs/sincronizacao-api-postgres.md).
 *
 * <p>Conexões: as mesmas variáveis da carga de demonstração ({@link ConfiguracaoMassa}), lidas do
 * ambiente ou do {@code .env}: {@code POSTGRES_HOST/PORT/DB/USER/PASSWORD} e
 * {@code NEO4J_HOST/BOLT_PORT/USER/PASSWORD}; as senhas são obrigatórias.
 *
 * <p>Falhas (docs/tratamento-falhas.md): retry com backoff na rota, dead-letter em
 * {@code integracao.dead_letter} e {@code spd.dlq}, e reprocessamento periódico das dead letters
 * pendentes, com os parâmetros {@code INTEGRADOR_RETRY_*} e {@code INTEGRADOR_REPROCESSO_*}
 * ({@link ConfiguracaoFalhas}).
 *
 * <p>Uso: {@code mvn -pl apps/integrador exec:java@integrador}. Encerra com Ctrl+C; se faltar variável
 * ou algum serviço não estiver acessível na partida, registra o erro e sai com código 1.
 */
public final class IntegradorMain {

    /**
     * Endereço do Redis quando {@code REDIS_URI} não está no ambiente do processo (essa variável não
     * é lida do {@code .env}).
     */
    public static final String URI_PADRAO = "redis://localhost:6379";

    /** Canais assinados. {@code spd.dlq} fica de fora de propósito: o integrador publica nele. */
    static final List<String> CANAIS = List.of(Canais.PG_EVENTS, Canais.NEO_EVENTS);

    /** Tempo limite de conexão com o Neo4j e das novas tentativas internas do driver. */
    static final Duration TIMEOUT_NEO4J = Duration.ofSeconds(2);
    static final Duration RETRY_INTERNO_NEO4J = Duration.ofSeconds(1);

    private static final System.Logger LOG = System.getLogger(IntegradorMain.class.getName());

    private IntegradorMain() {
    }

    /**
     * O que o integrador monta a partir da configuração. Todos os campos, exceto {@link #rotas} e
     * {@link #falhas}, precisam ser fechados ({@link #encerrar}).
     */
    record Componentes(EscritorNeo4j escritor, MapeadorIdsJdbc mapeador,
                       RepositorioEventosProcessadosJdbc processados, RepositorioDeadLetterJdbc deadLetters,
                       PublicadorDlqRedis publicadorDlq, EscritorNegocioJdbc negocio, ConfiguracaoFalhas falhas,
                       RotaRoteamento rotas) {
    }

    /**
     * Sobe o integrador e bloqueia a thread principal até o processo ser encerrado; o gancho de
     * encerramento fecha tudo na ordem de {@code encerrar}.
     *
     * @param args ignorados
     * @throws InterruptedException se a thread principal for interrompida enquanto espera
     */
    public static void main(String[] args) throws InterruptedException {
        CamelContext camel = new DefaultCamelContext();
        EscutaRedis escuta = null;
        Reprocessador reprocessador = null;
        Componentes componentes = null;
        try {
            ConfiguracaoFalhas falhas = ConfiguracaoFalhas.deAmbiente(chave -> ConfiguracaoMassa.variavel(chave, null));
            String redis = uriRedis(System.getenv("REDIS_URI"));
            componentes = montar(ConfiguracaoMassa.carregar(), redis, falhas);
            escuta = new EscutaRedis(RedisURI.create(redis), camel, CANAIS);
            reprocessador = new Reprocessador(componentes.deadLetters(), camel, falhas.limiteReprocesso());
            iniciar(camel, componentes.rotas(), escuta, reprocessador, falhas);
        } catch (Exception e) {
            LOG.log(System.Logger.Level.ERROR, "Falha ao iniciar o integrador: " + e.getMessage(), e);
            encerrar(reprocessador, escuta, camel, componentes);
            System.exit(1);
        }

        Reprocessador iniciado = reprocessador;
        EscutaRedis ouvindo = escuta;
        Componentes montados = componentes;
        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> encerrar(iniciado, ouvindo, camel, montados), "integrador-encerramento"));
        LOG.log(System.Logger.Level.INFO, "Integrador no ar. Ctrl+C para encerrar.");
        Thread.currentThread().join();
    }

    /**
     * Conecta ao Neo4j (criando as restrições) e ao PostgreSQL (criando o schema {@code integracao},
     * com {@code id_mapping}, {@code processed_event} e {@code dead_letter}), e monta tradutores (do
     * desktop e da API), receptor idempotente, dead-letter, escritor do esquema de negócio e rotas. O
     * repositório da dead-letter, o escritor de negócio e o publicador de {@code spd.dlq} abrem conexão
     * só no primeiro uso. Se algo falhar, fecha o que já abriu e
     * propaga a exceção.
     */
    static Componentes montar(ConfiguracaoMassa config, String redisUri, ConfiguracaoFalhas falhas) {
        EscritorNeo4j escritor = new EscritorNeo4j(config.neo4jUri(), config.neo4jUsuario(), config.neo4jSenha(),
                EscritorNeo4j.configuracaoIntegrador(TIMEOUT_NEO4J, RETRY_INTERNO_NEO4J));
        MapeadorIdsJdbc mapeador = null;
        try {
            escritor.preparar();
            mapeador = MapeadorIdsJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(), config.pgSenha());
            mapeador.garantirEsquema();
            // conexões próprias, abertas na primeira operação (não falham aqui)
            RepositorioEventosProcessadosJdbc processados = RepositorioEventosProcessadosJdbc.comDriverManager(
                    config.pgUrl(), config.pgUsuario(), config.pgSenha());
            RepositorioDeadLetterJdbc deadLetters = RepositorioDeadLetterJdbc.comDriverManager(
                    config.pgUrl(), config.pgUsuario(), config.pgSenha());
            EscritorNegocioJdbc negocio = EscritorNegocioJdbc.comDriverManager(
                    config.pgUrl(), config.pgUsuario(), config.pgSenha());
            PublicadorDlqRedis publicadorDlq = new PublicadorDlqRedis(RedisURI.create(redisUri));
            RotaRoteamento rotas = new RotaRoteamento(Tradutores.doDesktop(), mapeador, escritor, processados,
                    falhas, new EncaminhadorDlq(deadLetters, publicadorDlq),
                    new RotaRoteamento.DependenciasApi(Tradutores.daApi(), negocio));
            return new Componentes(escritor, mapeador, processados, deadLetters, publicadorDlq, negocio, falhas,
                    rotas);
        } catch (RuntimeException e) {
            if (mapeador != null) {
                mapeador.close();
            }
            escritor.close();
            throw e;
        }
    }

    /**
     * Adiciona as rotas, inicia o Camel, começa a ouvir o Redis e, por fim, agenda o reprocessamento
     * da dead-letter (o primeiro ciclo roda logo).
     */
    static void iniciar(CamelContext camel, RoutesBuilder rotas, EscutaRedis escuta, Reprocessador reprocessador,
                        ConfiguracaoFalhas falhas) throws Exception {
        camel.addRoutes(rotas);
        camel.start();
        escuta.start();
        reprocessador.iniciar(Duration.ofSeconds(falhas.intervaloReprocessoS()));
    }

    /**
     * Para o reprocessamento (esperando o ciclo em andamento), fecha a escuta (para de receber e
     * esvazia a fila), depois o Camel, o publicador de {@code spd.dlq}, o Neo4j e as conexões com o
     * PostgreSQL (escritor de negócio, mapeador, eventos processados e dead-letter). Tudo que usa as
     * conexões para antes delas. Falhas ao fechar são registradas e
     * não interrompem as demais. Qualquer argumento pode ser {@code null}.
     */
    static void encerrar(Reprocessador reprocessador, EscutaRedis escuta, CamelContext camel, Componentes componentes) {
        fechar("o reprocessamento da DLQ", reprocessador);
        fechar("a escuta do Redis", escuta);
        fechar("o Camel", camel);
        if (componentes != null) {
            fechar("o publicador de spd.dlq", componentes.publicadorDlq());
            fechar("o driver do Neo4j", componentes.escritor());
            fechar("a conexão do escritor de negócio", componentes.negocio());
            fechar("a conexão do mapeador de IDs", componentes.mapeador());
            fechar("a conexão dos eventos processados", componentes.processados());
            fechar("a conexão da dead-letter", componentes.deadLetters());
        }
    }

    private static void fechar(String descricao, AutoCloseable recurso) {
        if (recurso == null) {
            return;
        }
        try {
            recurso.close();
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Falha ao fechar " + descricao, e);
        }
    }

    static String uriRedis(String valorAmbiente) {
        return valorAmbiente == null || valorAmbiente.isBlank() ? URI_PADRAO : valorAmbiente;
    }
}
