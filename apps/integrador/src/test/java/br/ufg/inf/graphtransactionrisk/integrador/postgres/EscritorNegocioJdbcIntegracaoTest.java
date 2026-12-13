package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CLIENTE;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_A;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_B;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.DISPOSITIVO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.TRANSACAO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.clienteSemEndereco;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.decisao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.ServicosContainers;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApi;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * {@link EscritorNegocioJdbc} contra o PostgreSQL do container ({@link ServicosContainers}), com o
 * esquema de negócio real e as escritas montadas pelos tradutores reais da API. Cada teste parte
 * de bancos vazios. Sem Docker, os testes são ignorados.
 */
@Testcontainers(disabledWithoutDocker = true)
class EscritorNegocioJdbcIntegracaoTest {

    private static final Instant T1 = Instant.parse("2026-11-27T15:10:00Z");

    private EscritorNegocioJdbc escritor;
    private Connection pg;

    @BeforeEach
    void preparar() throws SQLException {
        ServicosContainers.limpar();
        escritor = new EscritorNegocioJdbc(() -> {
            try {
                return ServicosContainers.conectarPostgres();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        pg = ServicosContainers.conectarPostgres();
    }

    @AfterEach
    void fechar() throws SQLException {
        escritor.close();
        pg.close();
    }

    private EscritorNegocio.Resultado aplicar(String tipo, String entidade, UUID id, Map<String, Object> dados,
                                             Instant quando) {
        TradutorApi<?> tradutor = Tradutores.daApi().stream().filter(t -> t.entityType().equals(entidade))
                .findFirst().orElseThrow();
        return escritor.aplicar(tradutor.traduzir(EventosApi.evento(UUID.randomUUID(), quando, tipo, entidade, id, dados)));
    }

    private Object valor(String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = pg.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1) : null;
            }
        }
    }

    private static Instant instante(Object valor) {
        return ((java.sql.Timestamp) valor).toInstant();
    }

    private long contar(String tabela) throws SQLException {
        return ((Number) valor("SELECT count(*) FROM " + tabela)).longValue();
    }

    private Long pgId(UUID id) throws SQLException {
        Object v = valor("SELECT pg_id FROM integracao.id_mapping WHERE canonical_id = ?", id);
        return v == null ? null : ((Number) v).longValue();
    }

    private void criarCadastro() {
        aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);
        aplicar("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1);
        aplicar("account.created", "Account", CONTA_B, conta(CLIENTE, "B-1"), T1);
        aplicar("device.created", "Device", DISPOSITIVO, dispositivo(), T1);
    }

    @Test
    void customer_created_insere_endereco_cliente_e_mapeamento_na_mesma_transacao() throws SQLException {
        EscritorNegocio.Resultado r = aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);

        assertEquals(ResultadoAplicacao.APLICADO, r.resultado());
        assertEquals(r.pgId(), pgId(CLIENTE));
        assertEquals("Customer", valor("SELECT entity_type FROM integracao.id_mapping WHERE canonical_id = ?", CLIENTE));
        assertEquals(T1, instante(valor("SELECT last_occurred_at FROM integracao.id_mapping WHERE canonical_id = ?",
                CLIENTE)));
        assertEquals("Maria Souza", valor("SELECT name FROM customer WHERE id = ?", r.pgId()));
        assertEquals("12345678901", valor("SELECT document FROM customer WHERE id = ?", r.pgId()));
        assertEquals("Rua 10|250|Goiânia|GO|74000-000", valor("SELECT a.street || '|' || a.number || '|' || a.city "
                + "|| '|' || a.state || '|' || a.zip_code FROM customer c JOIN address a ON a.id = c.address_id "
                + "WHERE c.id = ?", r.pgId()));
    }

    @Test
    void customer_updated_atualiza_cliente_e_endereco_e_sem_endereco_mantem_o_endereco() throws SQLException {
        long pgId = aplicar("customer.created", "Customer", CLIENTE, cliente(), T1).pgId();
        Map<String, Object> dados = cliente();
        dados.put("name", "Maria S. Lima");
        dados.put("address", Map.of("street", "Av. 85", "number", "1", "city", "Goiânia", "state", "GO",
                "zipCode", "74080-010"));

        assertEquals(ResultadoAplicacao.APLICADO,
                aplicar("customer.updated", "Customer", CLIENTE, dados, T1.plusSeconds(10)).resultado());
        assertEquals("Maria S. Lima", valor("SELECT name FROM customer WHERE id = ?", pgId));
        assertEquals("Av. 85", valor("SELECT a.street FROM customer c JOIN address a ON a.id = c.address_id WHERE c.id = ?",
                pgId));
        assertEquals(1, contar("address"), "atualiza a linha ligada, não cria outra");

        Map<String, Object> semEndereco = clienteSemEndereco();
        semEndereco.put("name", "Maria Lima");
        aplicar("customer.updated", "Customer", CLIENTE, semEndereco, T1.plusSeconds(20));
        assertEquals("Maria Lima", valor("SELECT name FROM customer WHERE id = ?", pgId));
        assertEquals("Av. 85", valor("SELECT a.street FROM customer c JOIN address a ON a.id = c.address_id WHERE c.id = ?",
                pgId));
    }

    @Test
    void evento_mais_antigo_ou_igual_e_obsoleto_e_nao_altera_nada() throws SQLException {
        long pgId = aplicar("customer.created", "Customer", CLIENTE, cliente(), T1).pgId();
        Map<String, Object> antigo = cliente();
        antigo.put("name", "Antigo");

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, pgId),
                aplicar("customer.updated", "Customer", CLIENTE, antigo, T1.minusSeconds(1)));
        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, pgId),
                aplicar("customer.created", "Customer", CLIENTE, antigo, T1), "reentrega do created");
        assertEquals("Maria Souza", valor("SELECT name FROM customer WHERE id = ?", pgId));
        assertEquals(1, contar("customer"));
        assertEquals(1, contar("address"));
    }

    @Test
    void conta_resolve_o_titular_pelo_mapeamento_e_atualiza_e_exclui() throws SQLException {
        criarCadastro();
        long cliente = pgId(CLIENTE);
        long conta = pgId(CONTA_A);
        assertEquals(cliente, ((Number) valor("SELECT customer_id FROM account WHERE id = ?", conta)).longValue());
        assertEquals("ATIVA", valor("SELECT status FROM account WHERE id = ?", conta));

        Map<String, Object> bloqueada = conta(CLIENTE, "A-1");
        bloqueada.put("status", "BLOQUEADA");
        aplicar("account.updated", "Account", CONTA_A, bloqueada, T1.plusSeconds(5));
        assertEquals("BLOQUEADA", valor("SELECT status FROM account WHERE id = ?", conta));

        assertEquals(ResultadoAplicacao.APLICADO,
                aplicar("account.deleted", "Account", CONTA_B, Map.of(), T1.plusSeconds(5)).resultado());
        assertEquals(1, contar("account"));
        assertTrue(pgId(CONTA_B) != null, "mapeamento mantido após a exclusão (regra 6)");
        assertEquals(ResultadoAplicacao.OBSOLETO,
                aplicar("account.updated", "Account", CONTA_B, conta(CLIENTE, "B-1"), T1.plusSeconds(1)).resultado(),
                "updated atrasado não ressuscita");
        assertEquals(ResultadoAplicacao.OBSOLETO,
                aplicar("account.updated", "Account", CONTA_B, conta(CLIENTE, "B-1"), T1.plusSeconds(60)).resultado(),
                "nem um mais novo: a linha não existe mais");
        assertEquals(1, contar("account"));
    }

    @Test
    void filho_antes_do_pai_lanca_entidade_nao_sincronizada_sem_gravar_nada() throws SQLException {
        EntidadeNaoSincronizadaException erro = assertThrows(EntidadeNaoSincronizadaException.class,
                () -> aplicar("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1));

        assertEquals("Customer", erro.entityType());
        assertEquals(CLIENTE, erro.id());
        assertEquals(0, contar("account"));
        assertNull(pgId(CONTA_A));

        aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);
        assertEquals(ResultadoAplicacao.APLICADO,
                aplicar("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1).resultado());
    }

    @Test
    void updated_antes_do_created_e_deleted_sem_mapeamento() throws SQLException {
        assertThrows(EntidadeNaoSincronizadaException.class,
                () -> aplicar("device.updated", "Device", DISPOSITIVO, dispositivo(), T1));
        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, null),
                aplicar("device.deleted", "Device", DISPOSITIVO, Map.of(), T1));
        assertEquals(0, contar("device"));
    }

    @Test
    void dispositivo_com_os_opcional_e_exclusao() throws SQLException {
        Map<String, Object> semOs = dispositivo();
        semOs.remove("os");
        long pgId = aplicar("device.created", "Device", DISPOSITIVO, semOs, T1).pgId();
        assertNull(valor("SELECT os FROM device WHERE id = ?", pgId));
        assertEquals("fp-api", valor("SELECT fingerprint FROM device WHERE id = ?", pgId));

        aplicar("device.deleted", "Device", DISPOSITIVO, Map.of(), T1.plusSeconds(1));
        assertEquals(0, contar("device"));
    }

    @Test
    void account_device_faz_upsert_e_remove_sem_controle_de_ordem() throws SQLException {
        criarCadastro();
        aplicar("account_device.linked", "AccountDevice", null, uso(CONTA_A, DISPOSITIVO), T1);
        Map<String, Object> depois = uso(CONTA_A, DISPOSITIVO);
        depois.put("lastSeen", "2026-11-28T09:00:00Z");

        EscritorNegocio.Resultado r = aplicar("account_device.linked", "AccountDevice", null, depois, T1.minusSeconds(1));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.APLICADO, null), r);
        assertEquals(1, contar("account_device"));
        assertEquals(Instant.parse("2026-11-28T09:00:00Z"), instante(valor(
                "SELECT last_seen FROM account_device WHERE account_id = ? AND device_id = ?",
                pgId(CONTA_A), pgId(DISPOSITIVO))));

        aplicar("account_device.unlinked", "AccountDevice", null,
                Map.of("accountId", CONTA_A.toString(), "deviceId", DISPOSITIVO.toString()), T1);
        assertEquals(0, contar("account_device"));
    }

    @Test
    void account_device_com_dispositivo_nao_sincronizado_e_transitorio() {
        aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);
        aplicar("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1);
        EntidadeNaoSincronizadaException erro = assertThrows(EntidadeNaoSincronizadaException.class,
                () -> aplicar("account_device.linked", "AccountDevice", null, uso(CONTA_A, DISPOSITIVO), T1));
        assertEquals("Device", erro.entityType());
    }

    @Test
    void transacao_com_e_sem_dispositivo_e_duplicata_logica() throws SQLException {
        criarCadastro();
        long pgId = aplicar("transaction.created", "Transaction", TRANSACAO,
                transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1).pgId();

        assertEquals(new BigDecimal("5200.00"), valor("SELECT amount FROM \"transaction\" WHERE id = ?", pgId));
        assertEquals(pgId(CONTA_A), ((Number) valor("SELECT origin_account_id FROM \"transaction\" WHERE id = ?", pgId)).longValue());
        assertEquals(pgId(CONTA_B), ((Number) valor("SELECT destination_account_id FROM \"transaction\" WHERE id = ?", pgId)).longValue());
        assertEquals(pgId(DISPOSITIVO), ((Number) valor("SELECT device_id FROM \"transaction\" WHERE id = ?", pgId)).longValue());
        assertNull(valor("SELECT card_id FROM \"transaction\" WHERE id = ?", pgId));
        assertNull(valor("SELECT merchant_id FROM \"transaction\" WHERE id = ?", pgId));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, pgId), aplicar("transaction.created",
                "Transaction", TRANSACAO, transacao(CONTA_A, CONTA_B, null), T1.plusSeconds(30)));
        assertEquals(1, contar("\"transaction\""));

        UUID semDispositivo = UUID.randomUUID();
        long outra = aplicar("transaction.created", "Transaction", semDispositivo, transacao(CONTA_A, CONTA_B, null), T1).pgId();
        assertNull(valor("SELECT device_id FROM \"transaction\" WHERE id = ?", outra));
    }

    @Test
    void documento_duplicado_desfaz_tambem_o_endereco_ja_inserido() throws SQLException {
        aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);
        UUID outro = UUID.randomUUID();

        RestricaoNegocioException erro = assertThrows(RestricaoNegocioException.class,
                () -> aplicar("customer.created", "Customer", outro, cliente(), T1));

        assertEquals("23505", erro.sqlState());
        assertEquals(1, contar("customer"));
        assertEquals(1, contar("address"), "o address do segundo cliente foi desfeito no rollback");
        assertNull(pgId(outro));
        // a conexão continua utilizável
        assertEquals(ResultadoAplicacao.APLICADO,
                aplicar("device.created", "Device", DISPOSITIVO, dispositivo(), T1).resultado());
    }

    @Test
    void fingerprint_e_numero_de_conta_duplicados_sao_violacao_de_unicidade() {
        criarCadastro();
        assertEquals("23505", assertThrows(RestricaoNegocioException.class,
                () -> aplicar("device.created", "Device", UUID.randomUUID(), dispositivo(), T1)).sqlState());
        assertEquals("23505", assertThrows(RestricaoNegocioException.class,
                () -> aplicar("account.created", "Account", UUID.randomUUID(), conta(CLIENTE, "A-1"), T1)).sqlState());
    }

    @Test
    void excluir_cliente_com_contas_viola_a_chave_estrangeira_e_sem_contas_remove_cliente_e_endereco()
            throws SQLException {
        criarCadastro();
        RestricaoNegocioException erro = assertThrows(RestricaoNegocioException.class,
                () -> aplicar("customer.deleted", "Customer", CLIENTE, Map.of(), T1.plusSeconds(1)));
        assertEquals("23503", erro.sqlState());
        assertEquals(1, contar("customer"));
        assertEquals(T1, instante(valor("SELECT last_occurred_at FROM integracao.id_mapping WHERE canonical_id = ?",
                CLIENTE)), "last_occurred_at desfeito junto");

        aplicar("account.deleted", "Account", CONTA_A, Map.of(), T1.plusSeconds(1));
        aplicar("account.deleted", "Account", CONTA_B, Map.of(), T1.plusSeconds(1));
        assertEquals(ResultadoAplicacao.APLICADO,
                aplicar("customer.deleted", "Customer", CLIENTE, Map.of(), T1.plusSeconds(2)).resultado());
        assertEquals(0, contar("customer"));
        assertEquals(0, contar("address"));
    }

    @Test
    void uuid_ja_mapeado_para_outra_entidade_e_dado_invalido() {
        aplicar("customer.created", "Customer", CLIENTE, cliente(), T1);
        Map<String, Object> dados = new LinkedHashMap<>(dispositivo());
        assertThrows(DadoInvalidoException.class, () -> aplicar("device.created", "Device", CLIENTE, dados, T1));
    }

    @Test
    void entidade_criada_no_desktop_e_editada_pela_api_atualiza_a_mesma_linha() throws SQLException {
        // linha e mapeamento como o desktop + integrador deixariam (pg_id gerado pelo PostgreSQL)
        long endereco;
        long cliente;
        try (PreparedStatement ps = pg.prepareStatement(
                "INSERT INTO address (street, number, city, state, zip_code) VALUES ('R', '1', 'C', 'GO', '1') RETURNING id");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            endereco = rs.getLong(1);
        }
        try (PreparedStatement ps = pg.prepareStatement("INSERT INTO customer (name, document, created_at, address_id) "
                + "VALUES ('Do desktop', 'doc-desktop', now(), ?) RETURNING id")) {
            ps.setLong(1, endereco);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                cliente = rs.getLong(1);
            }
        }
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = pg.prepareStatement("INSERT INTO integracao.id_mapping (canonical_id, entity_type, "
                + "pg_id, last_occurred_at) VALUES (?, 'Customer', ?, ?)")) {
            ps.setObject(1, id);
            ps.setLong(2, cliente);
            ps.setObject(3, OffsetDateTime.parse("2026-11-27T10:00:00Z"));
            ps.executeUpdate();
        }

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.APLICADO, cliente),
                aplicar("customer.updated", "Customer", id, cliente(), T1));
        assertEquals("Maria Souza", valor("SELECT name FROM customer WHERE id = ?", cliente));
        assertEquals("Rua 10", valor("SELECT street FROM address WHERE id = ?", endereco));
        assertEquals(List.of(1L, 1L), List.of(contar("customer"), contar("address")));
    }

    // --- decisão de risco (transaction.decided) ---

    private static final Instant AVALIADA = Instant.parse("2026-11-27T15:12:00.250Z");

    /** O catálogo não existe num banco limpo: o teste cadastra as regras que usa. */
    private void catalogo(String... codigos) throws SQLException {
        try (PreparedStatement ps = pg.prepareStatement(
                "INSERT INTO risk_rule (code, description, weight) VALUES (?, ?, 10)")) {
            for (String codigo : codigos) {
                ps.setString(1, codigo);
                ps.setString(2, "Regra " + codigo);
                ps.executeUpdate();
            }
        }
    }

    private EscritorNegocio.Resultado decidir(int score, String decisao, Instant avaliadaEm, List<String> regras) {
        return aplicar("transaction.decided", "RiskDecision", TRANSACAO, decisao(score, decisao, avaliadaEm, regras),
                avaliadaEm.plusMillis(50));
    }

    /** Códigos ligados à decisão, em ordem alfabética e separados por vírgula ({@code null} se nenhum). */
    private Object regrasLigadas(long transacao) throws SQLException {
        return valor("SELECT string_agg(r.code, ',' ORDER BY r.code) FROM risk_decision_rule l "
                + "JOIN risk_rule r ON r.id = l.rule_id WHERE l.transaction_id = ?", transacao);
    }

    private long criarTransacao() throws SQLException {
        criarCadastro();
        aplicar("transaction.created", "Transaction", TRANSACAO, transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1);
        return pgId(TRANSACAO);
    }

    @Test
    void decisao_faz_upsert_regrava_as_regras_e_respeita_a_ordem_por_evaluated_at() throws SQLException {
        long tx = criarTransacao();
        catalogo("VALOR_ALTO", "CICLO", "VELOCIDADE");
        long mapeamentos = contar("integracao.id_mapping");

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.APLICADO, null),
                decidir(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "CICLO", "TEMPO_ESGOTADO")));
        assertEquals("70|BLOQUEAR", valor("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = ?", tx));
        assertEquals(AVALIADA, instante(valor("SELECT evaluated_at FROM risk_decision WHERE transaction_id = ?", tx)));
        assertEquals("CICLO,VALOR_ALTO", regrasLigadas(tx), "TEMPO_ESGOTADO não é ligado");
        assertEquals(mapeamentos, contar("integracao.id_mapping"), "RiskDecision não tem linha em id_mapping");
        assertEquals(T1, instante(valor("SELECT last_occurred_at FROM integracao.id_mapping WHERE canonical_id = ?",
                TRANSACAO)), "last_occurred_at da transação não muda");

        // mais recente: sobrescreve e regrava as regras
        assertEquals(ResultadoAplicacao.APLICADO,
                decidir(25, "APROVAR", AVALIADA.plusSeconds(5), List.of("VELOCIDADE")).resultado());
        assertEquals(1, contar("risk_decision"));
        assertEquals("25|APROVAR", valor("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = ?", tx));
        assertEquals("VELOCIDADE", regrasLigadas(tx));

        // mais antiga ou com o mesmo evaluatedAt: descartada, nada muda
        assertEquals(ResultadoAplicacao.OBSOLETO,
                decidir(90, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "CICLO")).resultado());
        assertEquals(ResultadoAplicacao.OBSOLETO,
                decidir(90, "BLOQUEAR", AVALIADA.plusSeconds(5), List.of("CICLO")).resultado());
        assertEquals("25|APROVAR", valor("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = ?", tx));
        assertEquals("VELOCIDADE", regrasLigadas(tx));

        // mais recente sem regras: apaga as ligações
        assertEquals(ResultadoAplicacao.APLICADO, decidir(0, "APROVAR", AVALIADA.plusSeconds(10), null).resultado());
        assertNull(regrasLigadas(tx));
        assertEquals(0, contar("risk_decision_rule"));
    }

    @Test
    void regra_fora_do_catalogo_desfaz_o_upsert_e_as_ligacoes() throws SQLException {
        long tx = criarTransacao();
        catalogo("VALOR_ALTO", "CICLO");
        decidir(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "CICLO"));

        RegraDesconhecidaException erro = assertThrows(RegraDesconhecidaException.class, () -> decidir(40, "REVISAR",
                AVALIADA.plusSeconds(5), List.of("VALOR_ALTO", "NOVA_1", "TEMPO_ESGOTADO", "NOVA_2")));

        assertEquals(List.of("NOVA_1", "NOVA_2"), erro.codigos());
        assertEquals("70|BLOQUEAR", valor("SELECT score || '|' || decision FROM risk_decision WHERE transaction_id = ?", tx),
                "o upsert foi desfeito");
        assertEquals(AVALIADA, instante(valor("SELECT evaluated_at FROM risk_decision WHERE transaction_id = ?", tx)));
        assertEquals("CICLO,VALOR_ALTO", regrasLigadas(tx), "as ligações antigas continuam");
        assertEquals(2, contar("risk_rule"), "o integrador não cria regras");

        // cadastrado o catálogo, o mesmo evento é aplicado
        catalogo("NOVA_1", "NOVA_2");
        assertEquals(ResultadoAplicacao.APLICADO, decidir(40, "REVISAR", AVALIADA.plusSeconds(5),
                List.of("VALOR_ALTO", "NOVA_1", "TEMPO_ESGOTADO", "NOVA_2")).resultado());
        assertEquals("NOVA_1,NOVA_2,VALOR_ALTO", regrasLigadas(tx));
    }

    @Test
    void decisao_de_transacao_nao_sincronizada_ou_sem_linha_nao_grava_nada() throws SQLException {
        catalogo("VALOR_ALTO");
        EntidadeNaoSincronizadaException erro = assertThrows(EntidadeNaoSincronizadaException.class,
                () -> decidir(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO")));
        assertEquals("Transaction", erro.entityType());
        assertEquals(TRANSACAO, erro.id());
        assertEquals(0, contar("risk_decision"));

        // mapeamento sem a linha de transaction: a chave estrangeira de risk_decision recusa
        try (PreparedStatement ps = pg.prepareStatement("INSERT INTO integracao.id_mapping (canonical_id, entity_type, "
                + "pg_id, last_occurred_at) VALUES (?, 'Transaction', 999999, ?)")) {
            ps.setObject(1, TRANSACAO);
            ps.setObject(2, OffsetDateTime.parse("2026-11-27T10:00:00Z"));
            ps.executeUpdate();
        }
        assertEquals("23503", assertThrows(RestricaoNegocioException.class,
                () -> decidir(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO"))).sqlState());
        assertEquals(0, contar("risk_decision"));
        assertEquals(0, contar("risk_decision_rule"));
    }
}
