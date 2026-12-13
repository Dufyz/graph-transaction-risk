package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import static br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria.uuid;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.dados;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.evento;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.revisao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Account;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.AccountDevice;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Device;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Transaction;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.TransactionReview;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class TradutoresTest {

    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();

    private static Map<String, Object> mapa(Object... paresChaveValor) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < paresChaveValor.length; i += 2) {
            m.put((String) paresChaveValor[i], paresChaveValor[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> sem(Map<String, Object> dados, String campo) {
        Map<String, Object> copia = new HashMap<>(dados);
        copia.remove(campo);
        return copia;
    }

    private static Map<String, Object> com(Map<String, Object> dados, String campo, Object valor) {
        Map<String, Object> copia = new HashMap<>(dados);
        copia.put(campo, valor);
        return copia;
    }

    // ---------- Customer ----------

    @ParameterizedTest
    @ValueSource(strings = {"customer.created", "customer.updated"})
    void customer_gravado_com_upsert_da_secao_6_1(String tipo) {
        TradutorCustomer tradutor = new TradutorCustomer();
        Traducao<Customer> t = tradutor.paraCanonico(evento(tipo, "Customer", 7L, cliente()), ids);

        UUID id = uuid("Customer", 7);
        assertEquals(new Traducao<>(Traducao.Acao.GRAVAR, "Customer", 7L,
                new Customer(id, "Ana Souza", "123.456.789-00", Instant.parse("2026-11-01T10:00:00Z"), null)), t);

        List<ComandoNeo4j> comandos = tradutor.paraNeo4j(t);
        assertEquals(1, comandos.size());
        assertTrue(comandos.get(0).cypher().startsWith("MERGE (c:Customer {id: $id})"));
        assertTrue(comandos.get(0).cypher().contains("c.createdAt = datetime($createdAt)"));
        assertEquals(mapa("id", id.toString(), "pgId", 7L, "name", "Ana Souza", "document", "123.456.789-00",
                "createdAt", "2026-11-01T10:00:00Z", "endereco", Map.of()), comandos.get(0).params());
    }

    @Test
    void customer_deleted_remove_o_no_com_detach_delete_e_mantem_o_mapeamento() {
        TradutorCustomer tradutor = new TradutorCustomer();
        Traducao<Customer> t = tradutor.paraCanonico(evento("customer.deleted", "Customer", 7L, Map.of()), ids);

        assertEquals(Traducao.Acao.REMOVER, t.acao());
        assertEquals(new Customer(uuid("Customer", 7), null, null, null, null), t.entidade());
        assertEquals(List.of(new ComandoNeo4j("MATCH (n:Customer {id: $id}) DETACH DELETE n",
                Map.of("id", uuid("Customer", 7).toString()))), tradutor.paraNeo4j(t));
        assertEquals(List.of("Customer:7"), ids.criados);
    }

    // ---------- Account ----------

    @ParameterizedTest
    @ValueSource(strings = {"account.created", "account.updated"})
    void account_resolve_o_titular_e_usa_o_upsert_da_secao_6_2(String tipo) {
        TradutorAccount tradutor = new TradutorAccount();
        Traducao<Account> t = tradutor.paraCanonico(evento(tipo, "Account", 42L, conta()), ids);

        assertEquals(new Account(uuid("Account", 42), uuid("Customer", 7), "0001-23456-7", "ATIVA",
                Instant.parse("2026-11-27T14:03:00Z")), t.entidade());
        ComandoNeo4j c = tradutor.paraNeo4j(t).get(0);
        assertTrue(c.cypher().contains("MERGE (a:Account {id: $id})"));
        assertTrue(c.cypher().contains("DELETE old"), "remove o vínculo com o titular antigo");
        assertTrue(c.cypher().contains("MERGE (c:Customer {id: $customerId})"), "cliente esboço");
        assertTrue(c.cypher().contains("MERGE (c)-[:OWNS]->(a)"));
        assertEquals(mapa("id", uuid("Account", 42).toString(), "pgId", 42L, "number", "0001-23456-7",
                "status", "ATIVA", "openedAt", "2026-11-27T14:03:00Z",
                "customerId", uuid("Customer", 7).toString()), c.params());
        assertEquals(Set.of("Account:42", "Customer:7"), Set.copyOf(ids.criados));
    }

    @Test
    void account_deleted_remove_o_no() {
        TradutorAccount tradutor = new TradutorAccount();
        List<ComandoNeo4j> comandos = tradutor.traduzir(evento("account.deleted", "Account", 42L, Map.of()), ids);

        assertEquals(List.of(new ComandoNeo4j("MATCH (n:Account {id: $id}) DETACH DELETE n",
                Map.of("id", uuid("Account", 42).toString()))), comandos);
    }

    @Test
    void account_com_status_fora_do_dominio_e_invalido() {
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class, () -> new TradutorAccount()
                .paraCanonico(evento("account.created", "Account", 42L, com(conta(), "status", "ACTIVE")), ids));
        assertTrue(e.getMessage().contains("ACTIVE"), e.getMessage());
    }

    // ---------- Device ----------

    @ParameterizedTest
    @ValueSource(strings = {"device.created", "device.updated"})
    void device_gravado_por_id(String tipo) {
        TradutorDevice tradutor = new TradutorDevice();
        Traducao<Device> t = tradutor.paraCanonico(evento(tipo, "Device", 13L, dispositivo()), ids);

        assertEquals(new Device(uuid("Device", 13), "fp-abc", "Android 15", Instant.parse("2026-11-20T08:00:00Z")),
                t.entidade());
        ComandoNeo4j c = tradutor.paraNeo4j(t).get(0);
        assertTrue(c.cypher().startsWith("MERGE (dv:Device {id: $id})"));
        assertEquals(mapa("id", uuid("Device", 13).toString(), "pgId", 13L, "fingerprint", "fp-abc",
                "os", "Android 15", "firstSeenAt", "2026-11-20T08:00:00Z"), c.params());
    }

    @Test
    void device_sem_os_opcional_grava_os_nulo() {
        List<ComandoNeo4j> comandos = new TradutorDevice()
                .traduzir(evento("device.created", "Device", 13L, sem(dispositivo(), "os")), ids);

        assertTrue(comandos.get(0).params().containsKey("os"));
        assertNull(comandos.get(0).params().get("os"));
    }

    @Test
    void device_deleted_remove_o_no() {
        assertEquals(List.of(new ComandoNeo4j("MATCH (n:Device {id: $id}) DETACH DELETE n",
                        Map.of("id", uuid("Device", 13).toString()))),
                new TradutorDevice().traduzir(evento("device.deleted", "Device", 13L, Map.of()), ids));
    }

    // ---------- AccountDevice ----------

    @Test
    void account_device_linked_cria_uses_device_com_esbocos() {
        TradutorAccountDevice tradutor = new TradutorAccountDevice();
        Traducao<AccountDevice> t = tradutor.paraCanonico(
                evento("account_device.linked", "AccountDevice", null, uso()), ids);

        assertEquals(new Traducao<>(Traducao.Acao.GRAVAR, "AccountDevice", null,
                new AccountDevice(uuid("Account", 42), uuid("Device", 13),
                        Instant.parse("2026-11-20T08:00:00Z"), Instant.parse("2026-11-27T14:00:00Z"))), t);
        ComandoNeo4j c = tradutor.paraNeo4j(t).get(0);
        assertTrue(c.cypher().contains("MERGE (a:Account {id: $accountId})"));
        assertTrue(c.cypher().contains("MERGE (dv:Device {id: $deviceId})"));
        assertTrue(c.cypher().contains("ON CREATE SET u.firstSeen = datetime($firstSeen)"));
        assertTrue(c.cypher().contains("SET u.lastSeen = datetime($lastSeen)"));
        assertEquals(mapa("accountId", uuid("Account", 42).toString(), "deviceId", uuid("Device", 13).toString(),
                "firstSeen", "2026-11-20T08:00:00Z", "lastSeen", "2026-11-27T14:00:00Z"), c.params());
    }

    @Test
    void account_device_unlinked_remove_so_o_relacionamento_e_aceita_datas_ausentes() {
        Map<String, Object> soIds = dados("accountPgId", 42L, "devicePgId", 13L);
        List<ComandoNeo4j> comandos = new TradutorAccountDevice()
                .traduzir(evento("account_device.unlinked", "AccountDevice", null, soIds), ids);

        assertEquals(1, comandos.size());
        assertTrue(comandos.get(0).cypher().contains("[u:USES_DEVICE]"));
        assertTrue(comandos.get(0).cypher().endsWith("DELETE u"));
        assertEquals(mapa("accountId", uuid("Account", 42).toString(), "deviceId", uuid("Device", 13).toString()),
                comandos.get(0).params());
    }

    @Test
    void account_device_linked_sem_last_seen_e_invalido() {
        assertThrows(DadoInvalidoException.class, () -> new TradutorAccountDevice()
                .traduzir(evento("account_device.linked", "AccountDevice", null, sem(uso(), "lastSeen")), ids));
    }

    // ---------- Transaction ----------

    @Test
    void transaction_created_resolve_contas_e_dispositivo_e_usa_o_upsert_da_secao_6_3() {
        TradutorTransaction tradutor = new TradutorTransaction();
        Traducao<Transaction> t = tradutor.paraCanonico(
                evento("transaction.created", "Transaction", 1001L, transacao()), ids);

        assertEquals(new Transaction(uuid("Transaction", 1001), uuid("Account", 42), uuid("Account", 57),
                new BigDecimal("5200.00"), "BRL", Instant.parse("2026-11-27T14:04:58Z"), "app",
                uuid("Device", 13)), t.entidade());
        ComandoNeo4j c = tradutor.paraNeo4j(t).get(0);
        assertTrue(c.cypher().contains("t.amount = toFloat($amount)"));
        assertTrue(c.cypher().contains("MERGE (o)-[:SENT]->(t)"));
        assertTrue(c.cypher().contains("MERGE (t)-[:RECEIVED_BY]->(d)"));
        assertTrue(!c.cypher().contains("Device"), "vínculo Transaction→Device não existe no modelo-grafo.md");
        assertEquals(mapa("id", uuid("Transaction", 1001).toString(), "pgId", 1001L, "amount", "5200.00",
                "currency", "BRL", "timestamp", "2026-11-27T14:04:58Z", "channel", "app",
                "originId", uuid("Account", 42).toString(), "destId", uuid("Account", 57).toString()), c.params());
    }

    @Test
    void transaction_sem_device_pg_id_fica_sem_device_id() {
        Traducao<Transaction> t = new TradutorTransaction().paraCanonico(
                evento("transaction.created", "Transaction", 1001L, sem(transacao(), "devicePgId")), ids);

        assertNull(t.entidade().deviceId());
        assertTrue(ids.buscar("Device", 13).isEmpty(), "não cria mapeamento de dispositivo");
    }

    @Test
    void transaction_preserva_o_valor_exato_do_texto() {
        ComandoNeo4j c = new TradutorTransaction().traduzir(
                evento("transaction.created", "Transaction", 1L, com(transacao(), "amount", "0.10")), ids).get(0);
        assertEquals("0.10", c.params().get("amount"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "", "1,50"})
    void transaction_com_valor_invalido_e_invalida(String valor) {
        assertThrows(DadoInvalidoException.class, () -> new TradutorTransaction().traduzir(
                evento("transaction.created", "Transaction", 1L, com(transacao(), "amount", valor)), ids));
    }

    @ParameterizedTest
    @ValueSource(strings = {"brl", "REAL", "R$"})
    void transaction_com_moeda_invalida_e_invalida(String moeda) {
        assertThrows(DadoInvalidoException.class, () -> new TradutorTransaction().traduzir(
                evento("transaction.created", "Transaction", 1L, com(transacao(), "currency", moeda)), ids));
    }

    // ---------- RiskDecision ----------

    @Test
    void revisao_do_analista_atualiza_a_decisao_no_no_da_transacao() {
        TradutorRiskDecision tradutor = new TradutorRiskDecision();
        Traducao<TransactionReview> t = tradutor.paraCanonico(
                evento("transaction.reviewed", "RiskDecision", 1001L, revisao()), ids);

        assertEquals(new TransactionReview(uuid("Transaction", 1001), "BLOQUEAR",
                Instant.parse("2026-11-28T10:00:00Z")), t.entidade());
        assertNull(t.pgId(), "a revisão não entra no controle de ordem da transação");
        ComandoNeo4j c = tradutor.paraNeo4j(t).get(0);
        assertTrue(c.cypher().startsWith("MERGE (t:Transaction {id: $id})"), c.cypher());
        assertTrue(c.cypher().contains("t.reviewedAt <= datetime($reviewedAt)"), c.cypher());
        assertEquals(mapa("id", uuid("Transaction", 1001).toString(), "decision", "BLOQUEAR",
                "reviewedAt", "2026-11-28T10:00:00Z"), c.params());
    }

    @Test
    void revisao_usa_o_mesmo_uuid_da_transacao_criada_antes() {
        UUID daTransacao = new TradutorTransaction().paraCanonico(
                evento("transaction.created", "Transaction", 1001L, transacao()), ids).entidade().id();

        Traducao<TransactionReview> t = new TradutorRiskDecision().paraCanonico(
                evento("transaction.reviewed", "RiskDecision", 1001L, revisao()), ids);

        assertEquals(daTransacao, t.entidade().transactionId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"REVISAR", "aprovar", "CANCELAR"})
    void revisao_so_aceita_aprovar_ou_bloquear(String decisao) {
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class, () -> new TradutorRiskDecision().traduzir(
                evento("transaction.reviewed", "RiskDecision", 1001L, com(revisao(), "decision", decisao)), ids));
        assertTrue(e.getMessage().contains(decisao), e.getMessage());
    }

    @Test
    void revisao_com_data_invalida_e_invalida() {
        assertThrows(DadoInvalidoException.class, () -> new TradutorRiskDecision().traduzir(
                evento("transaction.reviewed", "RiskDecision", 1001L, com(revisao(), "reviewedAt", "ontem")), ids));
    }

    // ---------- comum a todos ----------

    static Stream<Arguments> eventosValidos() {
        return Stream.of(
                Arguments.of(new TradutorCustomer(), "customer.created", "Customer", 7L, cliente()),
                Arguments.of(new TradutorCustomer(), "customer.updated", "Customer", 7L, cliente()),
                Arguments.of(new TradutorCustomer(), "customer.deleted", "Customer", 7L, Map.of()),
                Arguments.of(new TradutorAccount(), "account.created", "Account", 42L, conta()),
                Arguments.of(new TradutorAccount(), "account.updated", "Account", 42L, conta()),
                Arguments.of(new TradutorAccount(), "account.deleted", "Account", 42L, Map.of()),
                Arguments.of(new TradutorDevice(), "device.created", "Device", 13L, dispositivo()),
                Arguments.of(new TradutorDevice(), "device.updated", "Device", 13L, dispositivo()),
                Arguments.of(new TradutorDevice(), "device.deleted", "Device", 13L, Map.of()),
                Arguments.of(new TradutorAccountDevice(), "account_device.linked", "AccountDevice", null, uso()),
                Arguments.of(new TradutorAccountDevice(), "account_device.unlinked", "AccountDevice", null, uso()),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", 1001L, transacao()),
                Arguments.of(new TradutorRiskDecision(), "transaction.reviewed", "RiskDecision", 1001L, revisao()));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("eventosValidos")
    void mesmo_evento_duas_vezes_gera_comandos_identicos_e_um_unico_mapeamento(
            Tradutor<?> tradutor, String tipo, String entidade, Long pgId, Map<String, Object> dados) {
        CrudOperation e = evento(tipo, entidade, pgId, dados);

        List<ComandoNeo4j> primeira = tradutor.traduzir(e, ids);
        List<String> criadosNaPrimeira = List.copyOf(ids.criados);
        List<ComandoNeo4j> segunda = tradutor.traduzir(e, ids);

        assertEquals(primeira, segunda);
        assertEquals(criadosNaPrimeira, ids.criados, "a segunda vez não cria mapeamentos");
        assertTrue(tradutor.eventTypes().contains(tipo));
        assertEquals(entidade, tradutor.entityType());
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("eventosValidos")
    void evento_que_passou_pelo_json_traduz_igual(
            Tradutor<?> tradutor, String tipo, String entidade, Long pgId, Map<String, Object> dados) {
        CrudOperation original = evento(tipo, entidade, pgId, dados);
        CrudOperation viaJson = JsonEventos.deJson(JsonEventos.paraJson(original));

        assertEquals(tradutor.traduzir(original, ids), tradutor.traduzir(viaJson, ids));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("eventosValidos")
    void evento_da_api_e_invalido(Tradutor<?> tradutor, String tipo, String entidade, Long pgId,
                                  Map<String, Object> dados) {
        CrudOperation daApi = CrudOperation.daApi(tipo, entidade, UUID.randomUUID().toString(), UUID.randomUUID(), dados);
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(daApi, ids));
        assertTrue(e.getMessage().contains("source"), e.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tradutores")
    void tipo_de_outra_entidade_e_invalido(Tradutor<?> tradutor) {
        assertThrows(DadoInvalidoException.class,
                () -> tradutor.traduzir(evento("card.created", tradutor.entityType(), 1L, Map.of()), ids));
        assertThrows(DadoInvalidoException.class,
                () -> tradutor.traduzir(evento(tradutor.eventTypes().iterator().next(), "Outra", 1L, Map.of()), ids));
    }

    static Stream<Tradutor<?>> tradutores() {
        return Tradutores.doDesktop().stream();
    }

    static Stream<Arguments> camposObrigatorios() {
        return Stream.of(
                Arguments.of(new TradutorCustomer(), "customer.created", "Customer", cliente(), "name"),
                Arguments.of(new TradutorCustomer(), "customer.created", "Customer", cliente(), "document"),
                Arguments.of(new TradutorCustomer(), "customer.created", "Customer", cliente(), "createdAt"),
                Arguments.of(new TradutorAccount(), "account.created", "Account", conta(), "customerPgId"),
                Arguments.of(new TradutorAccount(), "account.created", "Account", conta(), "number"),
                Arguments.of(new TradutorAccount(), "account.created", "Account", conta(), "status"),
                Arguments.of(new TradutorAccount(), "account.created", "Account", conta(), "openedAt"),
                Arguments.of(new TradutorDevice(), "device.created", "Device", dispositivo(), "fingerprint"),
                Arguments.of(new TradutorDevice(), "device.created", "Device", dispositivo(), "firstSeenAt"),
                Arguments.of(new TradutorAccountDevice(), "account_device.linked", "AccountDevice", uso(), "accountPgId"),
                Arguments.of(new TradutorAccountDevice(), "account_device.unlinked", "AccountDevice", uso(), "devicePgId"),
                Arguments.of(new TradutorAccountDevice(), "account_device.linked", "AccountDevice", uso(), "firstSeen"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "originAccountPgId"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "destinationAccountPgId"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "amount"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "currency"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "timestamp"),
                Arguments.of(new TradutorTransaction(), "transaction.created", "Transaction", transacao(), "channel"),
                Arguments.of(new TradutorRiskDecision(), "transaction.reviewed", "RiskDecision", revisao(), "decision"),
                Arguments.of(new TradutorRiskDecision(), "transaction.reviewed", "RiskDecision", revisao(), "reviewedAt"));
    }

    @ParameterizedTest(name = "{1} sem {4}")
    @MethodSource("camposObrigatorios")
    void campo_obrigatorio_ausente_e_invalido(Tradutor<?> tradutor, String tipo, String entidade,
                                              Map<String, Object> dados, String campo) {
        Long pgId = "AccountDevice".equals(entidade) ? null : 1L;
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class,
                () -> tradutor.traduzir(evento(tipo, entidade, pgId, sem(dados, campo)), ids));
        assertTrue(e.getMessage().contains(campo), e.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tradutoresComPgId")
    void evento_sem_pg_id_no_payload_e_invalido(Tradutor<?> tradutor, String tipo) {
        DadoInvalidoException e = assertThrows(DadoInvalidoException.class,
                () -> tradutor.traduzir(evento(tipo, tradutor.entityType(), null, Map.of()), ids));
        assertTrue(e.getMessage().contains("pgId"), e.getMessage());
    }

    static Stream<Arguments> tradutoresComPgId() {
        return Stream.of(Arguments.of(new TradutorCustomer(), "customer.deleted"),
                Arguments.of(new TradutorAccount(), "account.deleted"),
                Arguments.of(new TradutorDevice(), "device.deleted"),
                Arguments.of(new TradutorTransaction(), "transaction.created"),
                Arguments.of(new TradutorRiskDecision(), "transaction.reviewed"));
    }

    @Test
    void tradutores_do_desktop_cobrem_as_seis_entidades_e_todos_os_eventos() {
        List<Tradutor<?>> todos = Tradutores.doDesktop();
        assertEquals(Set.of("Customer", "Account", "Device", "AccountDevice", "Transaction", "RiskDecision"),
                todos.stream().map(Tradutor::entityType).collect(Collectors.toSet()));
        assertEquals(Set.of("customer.created", "customer.updated", "customer.deleted",
                        "account.created", "account.updated", "account.deleted",
                        "device.created", "device.updated", "device.deleted",
                        "account_device.linked", "account_device.unlinked", "transaction.created",
                        "transaction.reviewed"),
                todos.stream().flatMap(t -> t.eventTypes().stream()).collect(Collectors.toSet()));
    }
}
