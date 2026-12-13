package br.ufg.inf.graphtransactionrisk.integrador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.EncaminhadorDlq;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.PublicadorDlqRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.RepositorioDeadLetterJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Convergência após falha: com o Neo4j fora do ar, o evento vai para a dead-letter
 * ({@code integracao.dead_letter} PENDENTE e mensagem em {@code spd.dlq}); quando o Neo4j volta, o
 * reprocessamento aplica o evento e os bancos convergem.
 *
 * <p>Usa PostgreSQL, Neo4j e Redis dos containers ({@link ServicosContainers}). O Neo4j fica "fora"
 * com {@code docker pause}, que mantém a porta mapeada (com stop/start ela mudaria). O escritor é
 * criado com tempos curtos (conexão de 1 s, sem retry interno do driver) e só depois da pausa, para
 * não reaproveitar uma conexão aberta antes dela, que ficaria esperando resposta sem limite.
 */
@Testcontainers(disabledWithoutDocker = true)
class ConvergenciaFalhasTest {

    private static final long ESPERA_MS = 30_000;
    private static final long PG_ID = 4_201L;

    private ConfiguracaoMassa config;
    private String redis;
    private MapeadorIdsJdbc mapeador;
    private RepositorioEventosProcessadosJdbc processados;
    private RepositorioDeadLetterJdbc deadLetters;
    private PublicadorDlqRedis publicadorDlq;
    private EscritorNeo4j escritor;
    private CamelContext camel;
    private EscutaRedis escuta;
    private Reprocessador reprocessador;
    private PublicadorRedis desktop;
    private RedisClient clienteDlq;
    private StatefulRedisPubSubConnection<String, String> assinaturaDlq;
    private final BlockingQueue<String> mensagensDlq = new LinkedBlockingQueue<>();

    @BeforeEach
    void subir() throws Exception {
        ServicosContainers.limpar();
        config = ServicosContainers.config();
        redis = ServicosContainers.redisUri();
        mapeador = MapeadorIdsJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(), config.pgSenha());
        mapeador.garantirEsquema();
        processados = RepositorioEventosProcessadosJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(),
                config.pgSenha());
        deadLetters = RepositorioDeadLetterJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(), config.pgSenha());
        publicadorDlq = new PublicadorDlqRedis(RedisURI.create(redis));

        // "operador" ouvindo spd.dlq, com conexão própria
        clienteDlq = RedisClient.create(redis);
        assinaturaDlq = clienteDlq.connectPubSub();
        assinaturaDlq.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String canal, String mensagem) {
                mensagensDlq.add(mensagem);
            }
        });
        assinaturaDlq.sync().subscribe(Canais.DLQ);
        desktop = new PublicadorRedis(redis, Canais.PG_EVENTS);
    }

    @AfterEach
    void fechar() {
        ServicosContainers.retomarNeo4j();
        IntegradorMain.encerrar(reprocessador, escuta, camel, new IntegradorMain.Componentes(escritor, mapeador,
                processados, deadLetters, publicadorDlq, null, ConfiguracaoFalhas.PADRAO, null));
        if (desktop != null) {
            desktop.close();
        }
        if (assinaturaDlq != null) {
            assinaturaDlq.close();
        }
        if (clienteDlq != null) {
            clienteDlq.shutdown();
        }
    }

    /** Escritor com tempos curtos, Camel com a rota real, escuta do Redis e reprocessador (sem agendamento). */
    private void subirIntegrador() throws Exception {
        escritor = new EscritorNeo4j(config.neo4jUri(), config.neo4jUsuario(), config.neo4jSenha(),
                EscritorNeo4j.configuracaoIntegrador(Duration.ofSeconds(1), Duration.ZERO));
        camel = new DefaultCamelContext();
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), mapeador, escritor, processados,
                FalhasParaTeste.semAtraso(1), new EncaminhadorDlq(deadLetters, publicadorDlq)));
        camel.start();
        escuta = new EscutaRedis(RedisURI.create(redis), camel, IntegradorMain.CANAIS);
        escuta.start();
        reprocessador = new Reprocessador(deadLetters, camel, ConfiguracaoFalhas.PADRAO.limiteReprocesso());
    }

    @Test
    void neo4j_fora_do_ar_vai_para_a_dlq_e_converge_quando_volta() throws Exception {
        long inicio = System.nanoTime();
        UUID eventId = UUID.randomUUID();
        CrudOperation evento = CrudOperation.doDesktop(eventId, Instant.now(), "customer.created", "Customer", PG_ID,
                Map.of("name", "Convergência", "document", "conv-" + PG_ID, "createdAt", Instant.now().toString()));

        ServicosContainers.pausarNeo4j();
        try {
            subirIntegrador();
            desktop.publicar(evento).get(5, TimeUnit.SECONDS);

            // dead letter PENDENTE no PostgreSQL...
            Linha linha = esperarLinha(eventId, "PENDENTE");
            assertEquals(2, linha.tentativas(), "1 tentativa + 1 retentativa");
            assertTrue(linha.erro().contains("Exception"), linha.erro());
            // ... e o envelope em spd.dlq
            String mensagem = mensagensDlq.poll(10, TimeUnit.SECONDS);
            assertNotNull(mensagem, "nada publicado em spd.dlq");
            JsonObject envelope = JsonParser.parseString(mensagem).getAsJsonObject();
            assertEquals(linha.id(), envelope.get("dlqId").getAsLong());
            assertEquals(eventId.toString(), envelope.get("eventId").getAsString());
            assertEquals("PENDENTE", envelope.get("status").getAsString());
            assertEquals(Canais.PG_EVENTS, envelope.get("canal").getAsString());
            assertTrue(envelope.get("evento").getAsString().contains(eventId.toString()));
        } finally {
            ServicosContainers.retomarNeo4j();
        }

        // Neo4j de volta: o reprocessamento converge (pode precisar de mais de um ciclo enquanto ele sobe)
        long limite = System.currentTimeMillis() + ESPERA_MS;
        while (!"REPROCESSADO".equals(esperarLinha(eventId, null).status()) && System.currentTimeMillis() < limite) {
            reprocessador.reprocessarPendentes();
            if (!"REPROCESSADO".equals(esperarLinha(eventId, null).status())) {
                Thread.sleep(500);
            }
        }

        Linha reprocessada = esperarLinha(eventId, "REPROCESSADO");
        assertEquals(1, contarNos(), "o cliente chegou ao Neo4j");
        assertTrue(eventoRegistrado(eventId), "o evento entrou em processed_event");
        assertEquals(1, contarLinhas(), "nenhuma linha nova: o reprocesso atualiza a mesma");
        // spd.dlq não é assinado pelo integrador: a mensagem publicada não volta como evento
        assertNull(mensagensDlq.poll(500, TimeUnit.MILLISECONDS), "nenhuma publicação nova em spd.dlq");
        assertEquals(2, reprocessada.tentativas(), "as tentativas da entrega original não mudam");

        long segundos = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - inicio);
        System.getLogger(getClass().getName()).log(System.Logger.Level.INFO,
                "Convergência em {0} s ({1} reprocesso(s) com falha)", segundos, reprocessada.reprocessos());
    }

    private record Linha(long id, String status, int tentativas, int reprocessos, String erro) {
    }

    /** A linha do evento; com {@code status} não nulo, espera até ele aparecer. */
    private Linha esperarLinha(UUID eventId, String status) throws Exception {
        long limite = System.currentTimeMillis() + ESPERA_MS;
        Linha atual = null;
        while (System.currentTimeMillis() < limite) {
            atual = buscar("SELECT id, status, tentativas, reprocessos, erro FROM integracao.dead_letter "
                    + "WHERE event_id = ?", eventId);
            if (status == null || (atual != null && status.equals(atual.status()))) {
                return atual;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("dead letter de " + eventId + " não chegou a " + status + "; última: " + atual);
    }

    private Linha buscar(String sql, UUID eventId) throws SQLException {
        try (Connection c = ServicosContainers.conectarPostgres(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, eventId);
            return ler(ps);
        }
    }

    private static Linha ler(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            return rs.next() ? new Linha(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getString(5))
                    : null;
        }
    }

    private long contarLinhas() throws SQLException {
        try (Connection c = ServicosContainers.conectarPostgres();
             PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM integracao.dead_letter");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private boolean eventoRegistrado(UUID eventId) throws SQLException {
        try (Connection c = ServicosContainers.conectarPostgres();
             PreparedStatement ps = c.prepareStatement("SELECT 1 FROM integracao.processed_event WHERE event_id = ?")) {
            ps.setObject(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Clientes com o pgId do teste no Neo4j. */
    private long contarNos() {
        try (Driver driver = ServicosContainers.driverNeo4j(); Session sessao = driver.session()) {
            return sessao.run("MATCH (c:Customer {pgId: $p}) RETURN count(c) AS n", Map.of("p", PG_ID))
                    .single().get("n").asLong();
        }
    }
}
