package br.ufg.inf.graphtransactionrisk.integrador.massa;

import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Cliente;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Conta;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Dispositivo;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Regra;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Transacao;
import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa.Uso;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Carga no PostgreSQL, nas tabelas criadas pelo desktop (Hibernate), mais o mapeamento de IDs do
 * integrador. Tudo acontece em uma única transação: ou carrega tudo, ou nada.
 *
 * <p>A limpeza identifica os dados de demonstração por prefixo (documento {@code demo-}, conta
 * {@code DEMO-}, fingerprint {@code demo-}), então nunca apaga dados cadastrados à mão.
 */
final class CargaPostgres {

    private static final List<String> TABELAS = List.of("address", "customer", "account", "device",
            "account_device", "transaction", "risk_decision", "risk_decision_rule", "risk_rule");

    private static final String CONTAS_DEMO = "(SELECT id FROM account WHERE number LIKE 'DEMO-%')";
    private static final String TRANSACOES_DEMO = "(SELECT id FROM \"transaction\" WHERE origin_account_id IN "
            + CONTAS_DEMO + " OR destination_account_id IN " + CONTAS_DEMO + ")";

    private CargaPostgres() {
    }

    /** @return ID do PostgreSQL de cada registro, pela chave ({@code conta:007} → 42) */
    static Map<String, Long> carregar(Connection c, DadosMassa dados) throws SQLException {
        verificarTabelas(c);
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            executarScript(c, "/db/schema-integracao.sql");
            limpar(c, dados);
            Map<String, Long> pgIds = inserir(c, dados);
            mapearIds(c, dados, pgIds);
            c.commit();
            return pgIds;
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(autoCommit);
        }
    }

    private static void verificarTabelas(Connection c) throws SQLException {
        List<String> faltando = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT to_regclass(?)")) {
            for (String tabela : TABELAS) {
                ps.setString(1, tabela);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    if (rs.getString(1) == null) {
                        faltando.add(tabela);
                    }
                }
            }
        }
        if (!faltando.isEmpty()) {
            throw new IllegalStateException("Tabelas ausentes no PostgreSQL: " + faltando
                    + ". O schema é criado pelo desktop (Hibernate): abra o app uma vez e rode a carga de novo.");
        }
    }

    private static void executarScript(Connection c, String recurso) throws SQLException {
        try (InputStream in = CargaPostgres.class.getResourceAsStream(recurso)) {
            if (in == null) {
                throw new IllegalStateException("Recurso não encontrado: " + recurso);
            }
            try (Statement st = c.createStatement()) {
                st.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao ler " + recurso, e);
        }
    }

    private static void limpar(Connection c, DadosMassa dados) throws SQLException {
        List<Object> enderecos = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT address_id FROM customer WHERE document LIKE 'demo-%'")) {
            while (rs.next()) {
                enderecos.add(rs.getLong(1));
            }
        }

        try (Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM risk_decision_rule WHERE transaction_id IN " + TRANSACOES_DEMO);
            st.executeUpdate("DELETE FROM risk_decision WHERE transaction_id IN " + TRANSACOES_DEMO);
            st.executeUpdate("DELETE FROM \"transaction\" WHERE id IN " + TRANSACOES_DEMO);
            st.executeUpdate("DELETE FROM card WHERE account_id IN " + CONTAS_DEMO);
            st.executeUpdate("DELETE FROM account_device WHERE account_id IN " + CONTAS_DEMO);
            st.executeUpdate("DELETE FROM account WHERE number LIKE 'DEMO-%'");
            st.executeUpdate("DELETE FROM customer WHERE document LIKE 'demo-%'");
            st.executeUpdate("DELETE FROM device WHERE fingerprint LIKE 'demo-%'");
        }

        Array idsEnderecos = c.createArrayOf("bigint", enderecos.toArray());
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM address WHERE id = ANY(?)")) {
            ps.setArray(1, idsEnderecos);
            ps.executeUpdate();
        }

        Array idsCanonicos = c.createArrayOf("uuid", dados.todosOsIds().toArray());
        try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM integracao.id_mapping WHERE canonical_id = ANY(?)")) {
            ps.setArray(1, idsCanonicos);
            ps.executeUpdate();
        }
    }

    private static Map<String, Long> inserir(Connection c, DadosMassa dados) throws SQLException {
        Map<String, Long> pg = new HashMap<>();
        Map<String, Long> regras = new HashMap<>();

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO risk_rule (code, description, weight) VALUES (?, ?, ?) "
                        + "ON CONFLICT (code) DO UPDATE SET description = EXCLUDED.description, "
                        + "weight = EXCLUDED.weight RETURNING id")) {
            for (Regra r : dados.regras()) {
                ps.setString(1, r.codigo());
                ps.setString(2, r.descricao());
                ps.setInt(3, r.peso());
                regras.put(r.codigo(), idRetornado(ps));
            }
        }

        try (PreparedStatement endereco = c.prepareStatement(
                "INSERT INTO address (street, number, city, state, zip_code) VALUES (?, ?, ?, ?, ?) RETURNING id");
             PreparedStatement cliente = c.prepareStatement(
                     "INSERT INTO customer (name, document, created_at, address_id) VALUES (?, ?, ?, ?) RETURNING id")) {
            for (Cliente cl : dados.clientes()) {
                endereco.setString(1, cl.rua());
                endereco.setString(2, cl.numero());
                endereco.setString(3, cl.cidade());
                endereco.setString(4, cl.uf());
                endereco.setString(5, cl.cep());
                long enderecoId = idRetornado(endereco);

                cliente.setString(1, cl.nome());
                cliente.setString(2, cl.documento());
                cliente.setObject(3, utc(cl.criadoEm()));
                cliente.setLong(4, enderecoId);
                pg.put(cl.chave(), idRetornado(cliente));
            }
        }

        try (PreparedStatement conta = c.prepareStatement(
                "INSERT INTO account (number, status, opened_at, customer_id) VALUES (?, ?, ?, ?) RETURNING id")) {
            for (Conta ct : dados.contas()) {
                conta.setString(1, ct.numero());
                conta.setString(2, ct.status());
                conta.setObject(3, utc(ct.abertaEm()));
                conta.setLong(4, pg.get(ct.clienteChave()));
                pg.put(ct.chave(), idRetornado(conta));
            }
        }

        try (PreparedStatement dispositivo = c.prepareStatement(
                "INSERT INTO device (fingerprint, os, first_seen_at) VALUES (?, ?, ?) RETURNING id")) {
            for (Dispositivo d : dados.dispositivos()) {
                dispositivo.setString(1, d.fingerprint());
                dispositivo.setString(2, d.os());
                dispositivo.setObject(3, utc(d.primeiraVezEm()));
                pg.put(d.chave(), idRetornado(dispositivo));
            }
        }

        try (PreparedStatement uso = c.prepareStatement(
                "INSERT INTO account_device (account_id, device_id, first_seen, last_seen) VALUES (?, ?, ?, ?)")) {
            for (Uso u : dados.usos()) {
                uso.setLong(1, pg.get(u.contaChave()));
                uso.setLong(2, pg.get(u.dispositivoChave()));
                uso.setObject(3, utc(u.primeiroUso()));
                uso.setObject(4, utc(u.ultimoUso()));
                uso.addBatch();
            }
            uso.executeBatch();
        }

        try (PreparedStatement tx = c.prepareStatement(
                "INSERT INTO \"transaction\" (amount, currency, \"timestamp\", channel, origin_account_id, "
                        + "destination_account_id, device_id) VALUES (?, 'BRL', ?, ?, ?, ?, ?) RETURNING id");
             PreparedStatement decisao = c.prepareStatement(
                     "INSERT INTO risk_decision (transaction_id, score, decision, evaluated_at) VALUES (?, ?, ?, ?)");
             PreparedStatement decisaoRegra = c.prepareStatement(
                     "INSERT INTO risk_decision_rule (transaction_id, rule_id) VALUES (?, ?)")) {
            for (Transacao t : dados.transacoes()) {
                tx.setBigDecimal(1, t.valor());
                tx.setObject(2, utc(t.momento()));
                tx.setString(3, t.canal());
                tx.setLong(4, pg.get(t.origemChave()));
                tx.setLong(5, pg.get(t.destinoChave()));
                tx.setLong(6, pg.get(t.dispositivoChave()));
                long id = idRetornado(tx);
                pg.put(t.chave(), id);

                decisao.setLong(1, id);
                decisao.setInt(2, t.score());
                decisao.setString(3, t.decisao());
                decisao.setObject(4, utc(DadosMassa.avaliadaEm(t)));
                decisao.addBatch();
                for (String codigo : t.regras()) {
                    decisaoRegra.setLong(1, id);
                    decisaoRegra.setLong(2, regras.get(codigo));
                    decisaoRegra.addBatch();
                }
            }
            decisao.executeBatch();
            decisaoRegra.executeBatch();
        }
        return pg;
    }

    private static void mapearIds(Connection c, DadosMassa dados, Map<String, Long> pg) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO integracao.id_mapping (canonical_id, entity_type, pg_id) VALUES (?, ?, ?)")) {
            for (Cliente x : dados.clientes()) {
                adicionar(ps, x.id(), "Customer", pg.get(x.chave()));
            }
            for (Conta x : dados.contas()) {
                adicionar(ps, x.id(), "Account", pg.get(x.chave()));
            }
            for (Dispositivo x : dados.dispositivos()) {
                adicionar(ps, x.id(), "Device", pg.get(x.chave()));
            }
            for (Transacao x : dados.transacoes()) {
                adicionar(ps, x.id(), "Transaction", pg.get(x.chave()));
            }
            ps.executeBatch();
        }
    }

    private static void adicionar(PreparedStatement ps, UUID canonico, String tipo, long pgId) throws SQLException {
        ps.setObject(1, canonico);
        ps.setString(2, tipo);
        ps.setLong(3, pgId);
        ps.addBatch();
    }

    private static long idRetornado(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static OffsetDateTime utc(Instant instante) {
        return OffsetDateTime.ofInstant(instante, ZoneOffset.UTC);
    }
}
