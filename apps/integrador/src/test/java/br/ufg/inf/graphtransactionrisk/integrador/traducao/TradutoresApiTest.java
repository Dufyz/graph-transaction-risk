package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CLIENTE;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_A;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_B;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.DISPOSITIVO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.MOMENTO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.TRANSACAO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.clienteSemEndereco;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.evento;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Account;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.AccountDevice;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Address;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Device;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Transaction;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tradutores da API ({@code spd.neo.events}): puros, sem serviço nenhum. */
class TradutoresApiTest {

    private static final Address ENDERECO = new Address("Rua 10", "250", "Goiânia", "GO", "74000-000");

    private static Map<String, Object> sem(Map<String, Object> dados, String campo) {
        Map<String, Object> copia = new LinkedHashMap<>(dados);
        copia.remove(campo);
        return copia;
    }

    private static Map<String, Object> com(Map<String, Object> dados, String campo, Object valor) {
        Map<String, Object> copia = new LinkedHashMap<>(dados);
        copia.put(campo, valor);
        return copia;
    }

    // --- Customer ---

    @Test
    void customer_created_monta_cliente_com_endereco_e_escrita_de_insercao() {
        TradutorApiCustomer tradutor = new TradutorApiCustomer();
        TraducaoApi<Customer> t = tradutor.paraCanonico(evento("customer.created", "Customer", CLIENTE, cliente()));

        assertEquals(new TraducaoApi<>(Acao.INSERIR, "Customer", CLIENTE, MOMENTO, new Customer(CLIENTE, "Maria Souza",
                "12345678901", Instant.parse("2026-11-27T15:10:00Z"), ENDERECO)), t);

        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals("Customer", e.entityType());
        assertEquals(Acao.INSERIR, e.acao());
        assertEquals(CLIENTE, e.canonicalId());
        assertEquals(MOMENTO, e.occurredAt());
        assertEquals(List.of("name", "document", "created_at"), List.copyOf(e.campos().keySet()));
        assertEquals(Instant.parse("2026-11-27T15:10:00Z"), e.campos().get("created_at"));
        assertTrue(e.chaves().isEmpty());
        assertEquals(Map.of("street", "Rua 10", "number", "250", "city", "Goiânia", "state", "GO",
                "zip_code", "74000-000"), e.endereco());
    }

    @Test
    void customer_created_sem_endereco_e_invalido() {
        CrudOperation evento = evento("customer.created", "Customer", CLIENTE, clienteSemEndereco());
        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class,
                () -> new TradutorApiCustomer().traduzir(evento));
        assertTrue(erro.getMessage().contains("address"), erro.getMessage());
    }

    @Test
    void customer_updated_sem_endereco_e_valido_e_nao_mexe_no_endereco() {
        EscritaNegocio e = new TradutorApiCustomer().traduzir(
                evento("customer.updated", "Customer", CLIENTE, clienteSemEndereco()));

        assertEquals(Acao.ATUALIZAR, e.acao());
        assertNull(e.endereco());
        assertEquals("Maria Souza", e.campos().get("name"));
    }

    @Test
    void customer_updated_com_endereco_leva_o_endereco() {
        EscritaNegocio e = new TradutorApiCustomer().traduzir(evento("customer.updated", "Customer", CLIENTE, cliente()));
        assertEquals("74000-000", e.endereco().get("zip_code"));
    }

    @Test
    void customer_deleted_so_leva_o_uuid() {
        TradutorApiCustomer tradutor = new TradutorApiCustomer();
        TraducaoApi<Customer> t = tradutor.paraCanonico(evento("customer.deleted", "Customer", CLIENTE, Map.of()));

        assertEquals(new Customer(CLIENTE, null, null, null, null), t.entidade());
        assertEquals(new EscritaNegocio("Customer", Acao.EXCLUIR, CLIENTE, MOMENTO, Map.of(), Map.of(), null),
                tradutor.paraPostgres(t));
    }

    @ParameterizedTest
    @ValueSource(strings = {"street", "number", "city", "state", "zipCode"})
    void campo_do_endereco_ausente_e_invalido(String campo) {
        Map<String, Object> dados = com(cliente(), "address", sem(EventosApi.endereco(), campo));
        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class, () -> new TradutorApiCustomer()
                .traduzir(evento("customer.created", "Customer", CLIENTE, dados)));
        assertTrue(erro.getMessage().contains("address." + campo), erro.getMessage());
    }

    @Test
    void endereco_que_nao_e_objeto_e_invalido() {
        Map<String, Object> dados = com(cliente(), "address", "Rua 10, 250");
        assertThrows(DadoInvalidoException.class, () -> new TradutorApiCustomer()
                .traduzir(evento("customer.created", "Customer", CLIENTE, dados)));
    }

    // --- Account ---

    @Test
    void account_created_e_updated_levam_o_titular_como_referencia_em_uuid() {
        TradutorApiAccount tradutor = new TradutorApiAccount();
        TraducaoApi<Account> t = tradutor.paraCanonico(evento("account.created", "Account", CONTA_A,
                conta(CLIENTE, "0001-1")));
        assertEquals(new Account(CONTA_A, CLIENTE, "0001-1", "ATIVA", Instant.parse("2026-11-27T15:11:00Z")),
                t.entidade());

        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals(Acao.INSERIR, e.acao());
        assertEquals(Map.of("customer_id", new Referencia("Customer", CLIENTE)), e.chaves());
        assertEquals(List.of("number", "status", "opened_at"), List.copyOf(e.campos().keySet()));
        assertNull(e.endereco());

        assertEquals(Acao.ATUALIZAR, tradutor.traduzir(evento("account.updated", "Account", CONTA_A,
                conta(CLIENTE, "0001-1"))).acao());
        assertEquals(Acao.EXCLUIR, tradutor.traduzir(evento("account.deleted", "Account", CONTA_A, Map.of())).acao());
        assertEquals(new Account(CONTA_A, null, null, null, null),
                tradutor.paraCanonico(evento("account.deleted", "Account", CONTA_A, Map.of())).entidade());
    }

    @Test
    void account_com_status_invalido_ou_titular_que_nao_e_uuid_e_invalido() {
        TradutorApiAccount tradutor = new TradutorApiAccount();
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("account.created", "Account",
                CONTA_A, com(conta(CLIENTE, "1"), "status", "SUSPENSA"))));
        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(
                evento("account.created", "Account", CONTA_A, com(conta(CLIENTE, "1"), "customerId", "7"))));
        assertTrue(erro.getMessage().contains("UUID inválido em customerId"), erro.getMessage());
    }

    // --- Device ---

    @Test
    void device_created_updated_deleted() {
        TradutorApiDevice tradutor = new TradutorApiDevice();
        TraducaoApi<Device> t = tradutor.paraCanonico(evento("device.created", "Device", DISPOSITIVO, dispositivo()));
        assertEquals(new Device(DISPOSITIVO, "fp-api", "iOS 19", Instant.parse("2026-11-27T15:00:00Z")), t.entidade());
        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals(List.of("fingerprint", "os", "first_seen_at"), List.copyOf(e.campos().keySet()));

        EscritaNegocio semOs = tradutor.traduzir(evento("device.updated", "Device", DISPOSITIVO, sem(dispositivo(), "os")));
        assertEquals(Acao.ATUALIZAR, semOs.acao());
        assertTrue(semOs.campos().containsKey("os"));
        assertNull(semOs.campos().get("os"), "os é opcional e vai nulo");

        assertEquals(new Device(DISPOSITIVO, null, null, null),
                tradutor.paraCanonico(evento("device.deleted", "Device", DISPOSITIVO, Map.of())).entidade());
    }

    // --- AccountDevice ---

    @Test
    void account_device_linked_e_unlinked_usam_as_chaves_em_uuid_sem_canonical_id() {
        TradutorApiAccountDevice tradutor = new TradutorApiAccountDevice();
        TraducaoApi<AccountDevice> t = tradutor.paraCanonico(
                evento("account_device.linked", "AccountDevice", null, uso(CONTA_A, DISPOSITIVO)));
        assertEquals(new AccountDevice(CONTA_A, DISPOSITIVO, Instant.parse("2026-11-27T15:00:00Z"),
                Instant.parse("2026-11-27T15:12:00Z")), t.entidade());
        assertNull(t.canonicalId());

        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals("AccountDevice", e.entityType());
        assertEquals(Acao.INSERIR, e.acao());
        assertNull(e.canonicalId());
        assertEquals(Map.of("account_id", new Referencia("Account", CONTA_A),
                "device_id", new Referencia("Device", DISPOSITIVO)), e.chaves());
        assertEquals(List.of("first_seen", "last_seen"), List.copyOf(e.campos().keySet()));

        EscritaNegocio desvincular = tradutor.traduzir(evento("account_device.unlinked", "AccountDevice", null,
                Map.of("accountId", CONTA_A.toString(), "deviceId", DISPOSITIVO.toString())));
        assertEquals(Acao.EXCLUIR, desvincular.acao());
        assertTrue(desvincular.campos().isEmpty());
        assertEquals(2, desvincular.chaves().size());
    }

    @Test
    void account_device_linked_sem_datas_ou_sem_chave_e_invalido() {
        TradutorApiAccountDevice tradutor = new TradutorApiAccountDevice();
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("account_device.linked",
                "AccountDevice", null, sem(uso(CONTA_A, DISPOSITIVO), "firstSeen"))));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("account_device.unlinked",
                "AccountDevice", null, Map.of("accountId", CONTA_A.toString()))));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("account.created",
                "AccountDevice", null, uso(CONTA_A, DISPOSITIVO))));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("account_device.linked",
                "Account", null, uso(CONTA_A, DISPOSITIVO))));
    }

    // --- Transaction ---

    @Test
    void transaction_created_com_dispositivo() {
        TradutorApiTransaction tradutor = new TradutorApiTransaction();
        TraducaoApi<Transaction> t = tradutor.paraCanonico(evento("transaction.created", "Transaction", TRANSACAO,
                transacao(CONTA_A, CONTA_B, DISPOSITIVO)));
        assertEquals(new Transaction(TRANSACAO, CONTA_A, CONTA_B, new BigDecimal("5200.00"), "BRL",
                Instant.parse("2026-11-27T15:11:58Z"), "app", DISPOSITIVO), t.entidade());

        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals(Acao.INSERIR, e.acao());
        assertEquals(List.of("amount", "currency", "timestamp", "channel"), List.copyOf(e.campos().keySet()));
        assertEquals(new BigDecimal("5200.00"), e.campos().get("amount"));
        assertEquals(Map.of("origin_account_id", new Referencia("Account", CONTA_A),
                "destination_account_id", new Referencia("Account", CONTA_B),
                "device_id", new Referencia("Device", DISPOSITIVO)), e.chaves());
    }

    @Test
    void transaction_created_sem_dispositivo_nao_tem_chave_de_device() {
        EscritaNegocio e = new TradutorApiTransaction().traduzir(evento("transaction.created", "Transaction",
                TRANSACAO, transacao(CONTA_A, CONTA_B, null)));
        assertFalse(e.chaves().containsKey("device_id"));
        assertEquals(2, e.chaves().size());
    }

    @Test
    void transaction_so_tem_criacao_e_valida_moeda_e_valor() {
        TradutorApiTransaction tradutor = new TradutorApiTransaction();
        assertEquals(Set.of("transaction.created"), tradutor.eventTypes());
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("transaction.created", "Transaction",
                TRANSACAO, com(transacao(CONTA_A, CONTA_B, null), "currency", "real"))));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("transaction.created", "Transaction",
                TRANSACAO, com(transacao(CONTA_A, CONTA_B, null), "amount", "muito"))));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento("transaction.updated", "Transaction",
                TRANSACAO, transacao(CONTA_A, CONTA_B, null))));
        assertEquals(new Transaction(TRANSACAO, null, null, null, null, null, null, null),
                tradutor.soId(TRANSACAO));
    }

    // --- regras comuns ---

    static Stream<Arguments> camposObrigatorios() {
        return Stream.of(
                Arguments.of(new TradutorApiCustomer(), "customer.created", "Customer", cliente(), "name"),
                Arguments.of(new TradutorApiCustomer(), "customer.updated", "Customer", cliente(), "document"),
                Arguments.of(new TradutorApiCustomer(), "customer.created", "Customer", cliente(), "createdAt"),
                Arguments.of(new TradutorApiAccount(), "account.created", "Account", conta(CLIENTE, "1"), "customerId"),
                Arguments.of(new TradutorApiAccount(), "account.updated", "Account", conta(CLIENTE, "1"), "number"),
                Arguments.of(new TradutorApiAccount(), "account.created", "Account", conta(CLIENTE, "1"), "openedAt"),
                Arguments.of(new TradutorApiDevice(), "device.created", "Device", dispositivo(), "fingerprint"),
                Arguments.of(new TradutorApiDevice(), "device.created", "Device", dispositivo(), "firstSeenAt"),
                Arguments.of(new TradutorApiTransaction(), "transaction.created", "Transaction",
                        transacao(CONTA_A, CONTA_B, null), "originAccountId"),
                Arguments.of(new TradutorApiTransaction(), "transaction.created", "Transaction",
                        transacao(CONTA_A, CONTA_B, null), "destinationAccountId"),
                Arguments.of(new TradutorApiTransaction(), "transaction.created", "Transaction",
                        transacao(CONTA_A, CONTA_B, null), "timestamp"),
                Arguments.of(new TradutorApiTransaction(), "transaction.created", "Transaction",
                        transacao(CONTA_A, CONTA_B, null), "channel"));
    }

    @ParameterizedTest(name = "{1} sem {4}")
    @MethodSource("camposObrigatorios")
    void campo_obrigatorio_ausente_e_dado_invalido(TradutorApi<?> tradutor, String tipo, String entidade,
                                                   Map<String, Object> dados, String campo) {
        UUID id = UUID.randomUUID();
        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class,
                () -> tradutor.traduzir(evento(tipo, entidade, id, sem(dados, campo))));
        assertTrue(erro.getMessage().contains(campo), erro.getMessage());
    }

    @Test
    void evento_do_desktop_entidade_errada_tipo_desconhecido_e_canonical_id_invalido_sao_recusados() {
        TradutorApiCustomer tradutor = new TradutorApiCustomer();
        DadoInvalidoException desktop = assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(
                Eventos.evento("customer.created", "Customer", 7L, cliente())));
        assertTrue(desktop.getMessage().contains("source deveria ser api"), desktop.getMessage());
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(
                evento("customer.created", "Account", CLIENTE, cliente())));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(
                evento("customer.merged", "Customer", CLIENTE, cliente())));
        assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(
                evento("customer.created", "Customer", null, cliente())));
        CrudOperation idInvalido = new CrudOperation(UUID.randomUUID(), "customer.created", "Customer", 1, MOMENTO,
                CrudOperation.Source.API, UUID.randomUUID(), new CrudOperation.Payload(null, "cliente-15", cliente()));
        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(idInvalido));
        assertTrue(erro.getMessage().contains("payload.canonicalId"), erro.getMessage());
    }

    @Test
    void tradutores_da_api_cobrem_as_cinco_entidades_e_a_decisao_de_risco() {
        Set<String> entidades = new HashSet<>();
        Tradutores.daApi().forEach(t -> entidades.add(t.entityType()));
        assertEquals(Set.of("Customer", "Account", "Device", "AccountDevice", "Transaction", "RiskDecision"),
                entidades);
        assertEquals(6, Tradutores.daApi().size(), "um tradutor por entityType");
        assertEquals(Set.of("customer.created", "customer.updated", "customer.deleted"),
                new TradutorApiCustomer().eventTypes());
        assertEquals(Set.of("device.created", "device.updated", "device.deleted"), new TradutorApiDevice().eventTypes());
    }
}
