package br.ufg.inf.graphtransactionrisk.integrador;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CLIENTE;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_A;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_B;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.DISPOSITIVO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.TRANSACAO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.decisao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Ponta a ponta do sentido API → PostgreSQL com PostgreSQL, Neo4j e Redis em containers
 * ({@link ServicosContainers}). Como a risk-api não publica cadastros em {@code spd.neo.events}, o teste
 * faz o papel dela: cria o nó no Neo4j (com o UUID e sem {@code pgId}) e publica o evento com um
 * {@code PublicadorRedis}. O integrador é montado como em produção ({@link IntegradorMain#montar}).
 * Cada teste parte de bancos vazios; nos de decisão de risco, o próprio teste cadastra as linhas de
 * {@code risk_rule} que usa. Sem Docker, os testes são ignorados.
 */
@Testcontainers(disabledWithoutDocker = true)
class SincronizacaoApiPontaAPontaTest {

    private static final long ESPERA_MS = 15_000;
    private static final Instant T1 = Instant.parse("2026-11-27T15:10:00Z");

    private IntegradorMain.Componentes componentes;
    private CamelContext camel;
    private EscutaRedis escuta;
    private Reprocessador reprocessador;
    private PublicadorRedis api;
    private PublicadorRedis desktop;
    private Driver neo4j;
    private RedisClient clienteEco;
    private StatefulRedisPubSubConnection<String, String> assinaturaEco;
    private final List<String> ecoNoCanalDoDesktop = new CopyOnWriteArrayList<>();

    @BeforeEach
    void subir() throws Exception {
        ServicosContainers.limpar();
        String redis = ServicosContainers.redisUri();
        neo4j = ServicosContainers.driverNeo4j();
        componentes = IntegradorMain.montar(ServicosContainers.config(), redis, FalhasParaTeste.SEM_ATRASO);
        camel = new DefaultCamelContext();
        escuta = new EscutaRedis(RedisURI.create(redis), camel, IntegradorMain.CANAIS);
        reprocessador = new Reprocessador(componentes.deadLetters(), camel, FalhasParaTeste.SEM_ATRASO.limiteReprocesso());
        IntegradorMain.iniciar(camel, componentes.rotas(), escuta, reprocessador, FalhasParaTeste.SEM_ATRASO);
        api = new PublicadorRedis(redis, Canais.NEO_EVENTS);
        desktop = new PublicadorRedis(redis, Canais.PG_EVENTS);

        // "sem eco": nada do que o integrador grava pode voltar como evento do desktop
        clienteEco = RedisClient.create(redis);
        assinaturaEco = clienteEco.connectPubSub();
        assinaturaEco.addListener(new RedisPubSubAdapter<>() {
            @Override
            public void message(String canal, String mensagem) {
                ecoNoCanalDoDesktop.add(mensagem);
            }
        });
        assinaturaEco.sync().subscribe(Canais.PG_EVENTS);
    }

    @AfterEach
    void fechar() {
        if (assinaturaEco != null) {
            assinaturaEco.close();
        }
        if (clienteEco != null) {
            clienteEco.shutdown();
        }
        if (api != null) {
            api.close();
        }
        if (desktop != null) {
            desktop.close();
        }
        if (componentes != null) {
            IntegradorMain.encerrar(reprocessador, escuta, camel, componentes);
        }
        if (neo4j != null) {
            neo4j.close();
        }
    }

    @Test
    void cadastros_da_api_chegam_ao_postgres_com_mapeamento_e_pg_id_no_no_sem_eco() throws Exception {
        criarNosComoAApi();
        CrudOperation clienteCriado = publicarApi("customer.created", "Customer", CLIENTE, cliente(), T1);
        publicarApi("account.created", "Account", CONTA_A, conta(CLIENTE, "API-A"), T1);
        publicarApi("account.created", "Account", CONTA_B, conta(CLIENTE, "API-B"), T1);
        publicarApi("device.created", "Device", DISPOSITIVO, dispositivo(), T1);
        publicarApi("account_device.linked", "AccountDevice", null, uso(CONTA_A, DISPOSITIVO), T1);
        publicarApi("transaction.created", "Transaction", TRANSACAO, transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1);

        esperarPg("transação inserida", "SELECT count(*) FROM \"transaction\"", n -> n == 1);
        esperarPg("vínculo conta-dispositivo inserido", "SELECT count(*) FROM account_device", n -> n == 1);
        long cliente = pgId(CLIENTE);
        long contaA = pgId(CONTA_A);
        long contaB = pgId(CONTA_B);
        long dispositivo = pgId(DISPOSITIVO);
        long transacao = pgId(TRANSACAO);
        assertEquals("Maria Souza|Rua 10|74000-000", texto("SELECT c.name || '|' || a.street || '|' || a.zip_code "
                + "FROM customer c JOIN address a ON a.id = c.address_id WHERE c.id = " + cliente));
        assertEquals(cliente, numero("SELECT customer_id FROM account WHERE id = " + contaA));
        assertEquals(contaA + "|" + contaB + "|" + dispositivo, texto("SELECT origin_account_id || '|' || "
                + "destination_account_id || '|' || device_id FROM \"transaction\" WHERE id = " + transacao));
        assertEquals(1, numero("SELECT count(*) FROM account_device WHERE account_id = " + contaA
                + " AND device_id = " + dispositivo));
        assertEquals(5, numero("SELECT count(*) FROM integracao.id_mapping"), "AccountDevice não tem mapeamento");

        for (Object[] no : List.of(new Object[] {"Customer", CLIENTE, cliente}, new Object[] {"Account", CONTA_A, contaA},
                new Object[] {"Account", CONTA_B, contaB}, new Object[] {"Device", DISPOSITIVO, dispositivo},
                new Object[] {"Transaction", TRANSACAO, transacao})) {
            long esperado = (long) no[2];
            esperarNeo4j("pgId no nó " + no[0] + " " + no[1], "MATCH (n:" + no[0] + " {id: $id}) RETURN n.pgId AS pgId",
                    Map.of("id", no[1].toString()), r -> !r.get("pgId").isNull() && r.get("pgId").asLong() == esperado);
        }

        // edição feita no desktop de um cliente criado pela API: pgId → mesmo UUID → mesmo nó
        Map<String, Object> editado = new LinkedHashMap<>(cliente());
        editado.put("name", "Maria Editada no Desktop");
        editado.put("address", Map.of("street", "Rua 20", "number", "5", "city", "Anápolis", "state", "GO",
                "zipCode", "75000-000"));
        desktop.publicar(CrudOperation.doDesktop(UUID.randomUUID(), T1.plusSeconds(60), "customer.updated", "Customer",
                cliente, editado)).get(5, TimeUnit.SECONDS);
        esperarNeo4j("nó da API atualizado pelo evento do desktop",
                "MATCH (c:Customer) RETURN count(c) AS n, collect(c.id)[0] AS id, collect(c.name)[0] AS nome, "
                        + "collect(c.addressCity)[0] AS cidade", Map.of(),
                r -> r.get("n").asLong() == 1 && CLIENTE.toString().equals(r.get("id").asString())
                        && "Maria Editada no Desktop".equals(r.get("nome").asString())
                        && "Anápolis".equals(r.get("cidade").asString()));

        // reentrega do mesmo evento da API (mesmo eventId): duplicata, nada é duplicado
        republicarApi(clienteCriado);
        // evento da API mais antigo que o último aplicado: descartado
        Map<String, Object> antigo = new LinkedHashMap<>(cliente());
        antigo.put("name", "Nome Antigo");
        CrudOperation atrasado = publicarApi("customer.updated", "Customer", CLIENTE, antigo, T1.plusSeconds(30));
        esperarPg("evento atrasado tratado (registrado em processed_event)",
                "SELECT count(*) FROM integracao.processed_event WHERE event_id = '" + atrasado.eventId() + "'", n -> n == 1);
        assertEquals(1, numero("SELECT count(*) FROM customer"));
        assertEquals(1, numero("SELECT count(*) FROM address"));
        assertEquals("Maria Souza", texto("SELECT name FROM customer WHERE id = " + cliente),
                "o desktop gravou o nome no grafo; o PostgreSQL só muda por evento da API ou pelo próprio desktop");
        assertEquals(1, numero("SELECT count(*) FROM integracao.processed_event WHERE event_id = '"
                + clienteCriado.eventId() + "'"));
        assertEquals(0, numero("SELECT count(*) FROM integracao.dead_letter"));

        // o único evento em spd.pg.events é o que o próprio teste publicou como desktop
        assertEquals(1, ecoNoCanalDoDesktop.size(), ecoNoCanalDoDesktop.toString());
    }

    @Test
    void filho_antes_do_pai_vira_dead_letter_pendente_e_converge_quando_o_pai_chega() throws Exception {
        criarNosComoAApi();
        CrudOperation contaCriada = publicarApi("account.created", "Account", CONTA_A, conta(CLIENTE, "API-A"), T1);

        esperarPg("dead letter PENDENTE da conta", "SELECT count(*) FROM integracao.dead_letter WHERE status = 'PENDENTE' "
                + "AND canal = 'spd.neo.events' AND event_id = '" + contaCriada.eventId() + "'", n -> n == 1);
        assertTrue(texto("SELECT erro FROM integracao.dead_letter").contains("EntidadeNaoSincronizadaException"));
        assertEquals(0, numero("SELECT count(*) FROM account"), "nenhuma linha esboço");

        publicarApi("customer.created", "Customer", CLIENTE, cliente(), T1);
        esperarPg("cliente inserido", "SELECT count(*) FROM customer", n -> n == 1);
        assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());

        assertEquals("REPROCESSADO", texto("SELECT status FROM integracao.dead_letter"));
        long conta = pgId(CONTA_A);
        assertEquals(pgId(CLIENTE), numero("SELECT customer_id FROM account WHERE id = " + conta));
        esperarNeo4j("pgId na conta", "MATCH (a:Account {id: $id}) RETURN a.pgId AS pgId",
                Map.of("id", CONTA_A.toString()), r -> !r.get("pgId").isNull() && r.get("pgId").asLong() == conta);
    }

    @Test
    void cliente_criado_no_desktop_chega_ao_neo4j_com_o_endereco_e_update_sem_endereco_o_mantem() throws Exception {
        long pgId = 4_242L;
        Map<String, Object> dados = new LinkedHashMap<>(cliente());
        desktop.publicar(CrudOperation.doDesktop(UUID.randomUUID(), T1, "customer.created", "Customer", pgId, dados))
                .get(5, TimeUnit.SECONDS);

        esperarNeo4j("nó com as propriedades de endereço",
                "MATCH (c:Customer {pgId: $pgId}) RETURN c.addressStreet AS rua, c.addressNumber AS numero, "
                        + "c.addressCity AS cidade, c.addressState AS uf, c.addressZipCode AS cep",
                Map.of("pgId", pgId), r -> "Rua 10".equals(r.get("rua").asString(null))
                        && "250".equals(r.get("numero").asString(null)) && "Goiânia".equals(r.get("cidade").asString(null))
                        && "GO".equals(r.get("uf").asString(null)) && "74000-000".equals(r.get("cep").asString(null)));

        Map<String, Object> semEndereco = new LinkedHashMap<>(EventosApi.clienteSemEndereco());
        semEndereco.put("name", "Sem endereço no evento");
        desktop.publicar(CrudOperation.doDesktop(UUID.randomUUID(), T1.plusSeconds(1), "customer.updated", "Customer",
                pgId, semEndereco)).get(5, TimeUnit.SECONDS);
        esperarNeo4j("nome atualizado e endereço mantido",
                "MATCH (c:Customer {pgId: $pgId}) RETURN c.name AS nome, c.addressStreet AS rua", Map.of("pgId", pgId),
                r -> "Sem endereço no evento".equals(r.get("nome").asString()) && "Rua 10".equals(r.get("rua").asString(null)));
    }

    // --- decisão de risco (transaction.decided) ---

    private static final Instant AVALIADA = Instant.parse("2026-11-27T15:12:00.250Z");

    /** Cadastro e transação criados pela API, como em produção; devolve o pg_id da transação. */
    private long criarTransacaoComoAApi() throws Exception {
        criarNosComoAApi();
        publicarApi("customer.created", "Customer", CLIENTE, cliente(), T1);
        publicarApi("account.created", "Account", CONTA_A, conta(CLIENTE, "API-A"), T1);
        publicarApi("account.created", "Account", CONTA_B, conta(CLIENTE, "API-B"), T1);
        publicarApi("device.created", "Device", DISPOSITIVO, dispositivo(), T1);
        publicarApi("transaction.created", "Transaction", TRANSACAO, transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1);
        esperarPg("transação inserida", "SELECT count(*) FROM \"transaction\"", n -> n == 1);
        return pgId(TRANSACAO);
    }

    private void catalogo(String... codigos) throws Exception {
        try (Connection pg = ServicosContainers.conectarPostgres();
             PreparedStatement ps = pg.prepareStatement("INSERT INTO risk_rule (code, description, weight) VALUES (?, ?, 10)")) {
            for (String codigo : codigos) {
                ps.setString(1, codigo);
                ps.setString(2, "Regra " + codigo);
                ps.executeUpdate();
            }
        }
    }

    private CrudOperation publicarDecisao(int score, String decisao, List<String> regras) throws Exception {
        return publicarApi("transaction.decided", "RiskDecision", TRANSACAO, decisao(score, decisao, AVALIADA, regras),
                AVALIADA.plusMillis(50));
    }

    private Object regrasLigadas(long transacao) throws Exception {
        return consultar("SELECT string_agg(r.code, ',' ORDER BY r.code) FROM risk_decision_rule l "
                + "JOIN risk_rule r ON r.id = l.rule_id WHERE l.transaction_id = " + transacao);
    }

    @Test
    void decisao_da_api_chega_ao_postgres_com_as_regras_sem_tocar_o_no_nem_ecoar() throws Exception {
        long transacao = criarTransacaoComoAApi();
        catalogo("VALOR_ALTO", "CICLO");
        long mapeamentos = numero("SELECT count(*) FROM integracao.id_mapping");

        CrudOperation decidida = publicarDecisao(70, "BLOQUEAR", List.of("VALOR_ALTO", "CICLO", "TEMPO_ESGOTADO"));

        esperarPg("decisão registrada em processed_event", "SELECT count(*) FROM integracao.processed_event "
                + "WHERE event_id = '" + decidida.eventId() + "'", n -> n == 1);
        assertEquals("70|BLOQUEAR", texto("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = "
                + transacao));
        assertEquals("CICLO,VALOR_ALTO", regrasLigadas(transacao));
        assertEquals(mapeamentos, numero("SELECT count(*) FROM integracao.id_mapping"), "decisão sem id_mapping");
        assertEquals(0, numero("SELECT count(*) FROM integracao.dead_letter"));
        try (Session s = neo4j.session()) {
            assertEquals(transacao, s.run("MATCH (t:Transaction {id: $id}) RETURN t.pgId AS pgId",
                    Map.of("id", TRANSACAO.toString())).single().get("pgId").asLong());
            assertEquals(0, s.run("MATCH (n:RiskDecision) RETURN count(n) AS n").single().get("n").asLong());
        }

        // reentrega (mesmo eventId) não duplica; avaliação mais antiga é descartada
        republicarApi(decidida);
        CrudOperation antiga = publicarApi("transaction.decided", "RiskDecision", TRANSACAO,
                decisao(10, "APROVAR", AVALIADA.minusSeconds(60), List.of()), AVALIADA.plusSeconds(1));
        esperarPg("decisão antiga tratada", "SELECT count(*) FROM integracao.processed_event WHERE event_id = '"
                + antiga.eventId() + "'", n -> n == 1);
        assertEquals("70|BLOQUEAR", texto("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = "
                + transacao));
        assertEquals(2, numero("SELECT count(*) FROM risk_decision_rule"));
        assertTrue(ecoNoCanalDoDesktop.isEmpty(), ecoNoCanalDoDesktop.toString());
    }

    @Test
    void decisao_antes_da_transacao_vira_dead_letter_pendente_e_converge_quando_a_transacao_chega() throws Exception {
        catalogo("VALOR_ALTO");
        CrudOperation decidida = publicarDecisao(30, "APROVAR", List.of("VALOR_ALTO"));

        esperarPg("dead letter PENDENTE da decisão", "SELECT count(*) FROM integracao.dead_letter WHERE status = "
                + "'PENDENTE' AND event_id = '" + decidida.eventId() + "'", n -> n == 1);
        assertTrue(texto("SELECT erro FROM integracao.dead_letter").contains("EntidadeNaoSincronizadaException"));
        assertEquals(0, numero("SELECT count(*) FROM risk_decision"));

        long transacao = criarTransacaoComoAApi();
        assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());

        assertEquals("REPROCESSADO", texto("SELECT status FROM integracao.dead_letter"));
        assertEquals("30|APROVAR", texto("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = "
                + transacao));
        assertEquals("VALOR_ALTO", regrasLigadas(transacao));
    }

    @Test
    void decisao_com_regra_fora_do_catalogo_fica_pendente_e_converge_depois_do_cadastro_da_regra() throws Exception {
        long transacao = criarTransacaoComoAApi();
        catalogo("VALOR_ALTO");
        CrudOperation decidida = publicarDecisao(55, "REVISAR", List.of("VALOR_ALTO", "REGRA_NOVA"));

        esperarPg("dead letter PENDENTE da decisão", "SELECT count(*) FROM integracao.dead_letter WHERE status = "
                + "'PENDENTE' AND event_id = '" + decidida.eventId() + "'", n -> n == 1);
        assertTrue(texto("SELECT erro FROM integracao.dead_letter").contains("REGRA_NOVA"));
        assertEquals(1, numero("SELECT tentativas FROM integracao.dead_letter"), "sem retry");
        assertEquals(0, numero("SELECT count(*) FROM risk_decision"), "nada gravado");
        assertNull(regrasLigadas(transacao));

        catalogo("REGRA_NOVA");
        assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());

        assertEquals("REPROCESSADO", texto("SELECT status FROM integracao.dead_letter"));
        assertEquals("55|REVISAR", texto("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = "
                + transacao));
        assertEquals("REGRA_NOVA,VALOR_ALTO", regrasLigadas(transacao));
    }

    /** O que a API faria antes de publicar: grava os nós com o UUID que gerou, sem pgId. */
    private void criarNosComoAApi() {
        try (Session s = neo4j.session()) {
            s.executeWrite(tx -> {
                tx.run("CREATE (:Customer {id: $c, name: 'Maria Souza'}) "
                                + "CREATE (:Account {id: $a, number: 'API-A'}) CREATE (:Account {id: $b, number: 'API-B'}) "
                                + "CREATE (:Device {id: $d, fingerprint: 'fp-api'}) CREATE (:Transaction {id: $t})",
                        Map.of("c", CLIENTE.toString(), "a", CONTA_A.toString(), "b", CONTA_B.toString(),
                                "d", DISPOSITIVO.toString(), "t", TRANSACAO.toString())).consume();
                return null;
            });
        }
    }

    private CrudOperation publicarApi(String tipo, String entidade, UUID id, Map<String, Object> dados, Instant quando)
            throws Exception {
        CrudOperation evento = EventosApi.evento(UUID.randomUUID(), quando, tipo, entidade, id, dados);
        republicarApi(evento);
        return evento;
    }

    private void republicarApi(CrudOperation evento) throws Exception {
        assertTrue(api.publicar(evento).get(5, TimeUnit.SECONDS) >= 1, "ninguém assinou " + Canais.NEO_EVENTS);
    }

    private long pgId(UUID id) throws Exception {
        return numero("SELECT pg_id FROM integracao.id_mapping WHERE canonical_id = '" + id + "'");
    }

    private long numero(String sql) throws Exception {
        return ((Number) Objects.requireNonNull(consultar(sql), sql)).longValue();
    }

    private String texto(String sql) throws Exception {
        return String.valueOf(consultar(sql));
    }

    private Object consultar(String sql) throws Exception {
        try (Connection pg = ServicosContainers.conectarPostgres();
             PreparedStatement ps = pg.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getObject(1) : null;
        }
    }

    private void esperarPg(String descricao, String sqlContagem, Predicate<Long> condicao) throws Exception {
        long limite = System.currentTimeMillis() + ESPERA_MS;
        long ultimo = -1;
        while (System.currentTimeMillis() < limite) {
            ultimo = numero(sqlContagem);
            if (condicao.test(ultimo)) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Em " + ESPERA_MS + " ms não ocorreu: " + descricao + ". Último valor: " + ultimo);
    }

    private void esperarNeo4j(String descricao, String cypher, Map<String, Object> params, Predicate<Record> condicao)
            throws InterruptedException {
        long limite = System.currentTimeMillis() + ESPERA_MS;
        String ultimo = "nenhum resultado";
        while (System.currentTimeMillis() < limite) {
            try (Session s = neo4j.session()) {
                List<Record> linhas = s.run(cypher, params).list();
                if (!linhas.isEmpty()) {
                    ultimo = linhas.get(0).asMap().toString();
                    if (condicao.test(linhas.get(0))) {
                        return;
                    }
                }
            }
            Thread.sleep(100);
        }
        fail("Em " + ESPERA_MS + " ms não ocorreu: " + descricao + ". Último resultado: " + ultimo);
    }
}
