package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * {@link EscritorNegocioJdbc} com JDBC simulado (Mockito): controle da transação, conexão
 * reaproveitada e descartada, tradução das {@link SQLException}. As regras de negócio contra um
 * PostgreSQL de verdade ficam em {@link EscritorNegocioJdbcIntegracaoTest}.
 */
class EscritorNegocioJdbcTest {

    private static final Instant T = Instant.parse("2026-11-27T15:10:00Z");
    private static final UUID CLIENTE = UUID.randomUUID();

    private static final class Fornecedor implements Supplier<Connection> {
        private final Deque<Connection> fila = new ArrayDeque<>();
        private int chamadas;

        Fornecedor(Connection... conexoes) {
            fila.addAll(List.of(conexoes));
        }

        @Override
        public Connection get() {
            chamadas++;
            return fila.size() > 1 ? fila.poll() : fila.peek();
        }
    }

    /**
     * Conexão simulada. {@code mapeado}: o SELECT do mapeamento devolve (entidade, 15); senão, nada.
     * INSERTs com RETURNING devolvem ids crescentes a partir de 100; UPDATEs alteram {@code alteradas}
     * linhas. {@code sqls} guarda o SQL de cada comando preparado e {@code preparados}, o último
     * comando de cada SQL. {@code paiMapeado}: se o SELECT do pai acha o pg_id (7). {@code catalogo}:
     * linhas (code, id) devolvidas pelo SELECT de {@code risk_rule}.
     */
    private static final class Banco {
        final Connection conexao = mock(Connection.class);
        final List<String> sqls = new ArrayList<>();
        final Map<String, PreparedStatement> preparados = new HashMap<>();
        final Map<String, Long> catalogo = new LinkedHashMap<>();
        final AtomicLong ids = new AtomicLong(100);
        boolean paiMapeado = true;

        Banco(String mapeado, int alteradas) throws SQLException {
            when(conexao.isClosed()).thenReturn(false);
            when(conexao.isValid(anyInt())).thenReturn(true);
            when(conexao.prepareStatement(anyString())).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                sqls.add(sql);
                PreparedStatement ps = mock(PreparedStatement.class);
                ResultSet rs = mock(ResultSet.class);
                if (sql.equals(EscritorNegocioJdbc.BUSCAR_MAPEAMENTO)) {
                    when(rs.next()).thenReturn(mapeado != null);
                    when(rs.getString(1)).thenReturn(mapeado);
                    when(rs.getLong(2)).thenReturn(15L);
                } else if (sql.equals(EscritorNegocioJdbc.BUSCAR_PAI)) {
                    when(rs.next()).thenReturn(paiMapeado);
                    when(rs.getLong(1)).thenReturn(7L);
                } else if (sql.equals(EscritorNegocioJdbc.BUSCAR_REGRAS)) {
                    Iterator<Map.Entry<String, Long>> linhas = new ArrayList<>(catalogo.entrySet()).iterator();
                    AtomicReference<Map.Entry<String, Long>> atual = new AtomicReference<>();
                    when(rs.next()).thenAnswer(x -> {
                        atual.set(linhas.hasNext() ? linhas.next() : null);
                        return atual.get() != null;
                    });
                    when(rs.getString(1)).thenAnswer(x -> atual.get().getKey());
                    when(rs.getLong(2)).thenAnswer(x -> atual.get().getValue());
                } else {
                    when(rs.next()).thenReturn(true, false);
                    when(rs.getLong(1)).thenAnswer(x -> ids.getAndIncrement());
                }
                when(ps.executeQuery()).thenReturn(rs);
                when(ps.executeUpdate()).thenReturn(alteradas);
                preparados.put(sql, ps);
                return ps;
            });
        }
    }

    private static EscritaNegocio clienteNovo(Acao acao) {
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("name", "Maria");
        campos.put("created_at", T);
        Map<String, Object> endereco = new LinkedHashMap<>();
        endereco.put("street", "Rua 10");
        endereco.put("zip_code", "74000-000");
        return new EscritaNegocio("Customer", acao, CLIENTE, T, campos, Map.of(), endereco);
    }

    private static EscritaNegocio conta(Acao acao) {
        return new EscritaNegocio("Account", acao, UUID.randomUUID(), T, Map.of("number", "1"),
                Map.of("customer_id", new Referencia("Customer", CLIENTE)), null);
    }

    private static final UUID TRANSACAO = UUID.randomUUID();

    private static EscritaNegocio decisao(Acao acao, String... regras) {
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("score", 70);
        campos.put("decision", "BLOQUEAR");
        campos.put("evaluated_at", T);
        return new EscritaNegocio(EscritaNegocio.RISK_DECISION, acao, TRANSACAO, T, campos,
                Map.of("transaction_id", new Referencia("Transaction", TRANSACAO)), null, List.of(regras));
    }

    @Test
    void decisao_nova_faz_upsert_regrava_as_regras_e_commit_sem_mexer_no_id_mapping() throws SQLException {
        Banco banco = new Banco(null, 1);
        banco.catalogo.put("VALOR_ALTO", 5L);
        banco.catalogo.put("CICLO", 6L);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        EscritorNegocio.Resultado r = escritor.aplicar(decisao(Acao.INSERIR, "VALOR_ALTO", "CICLO", "TEMPO_ESGOTADO",
                "VALOR_ALTO"));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.APLICADO, null), r, "sem pgId: não toca o Neo4j");
        assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_PAI, EscritorNegocioJdbc.GRAVAR_DECISAO,
                EscritorNegocioJdbc.BUSCAR_REGRAS, EscritorNegocioJdbc.DESLIGAR_REGRAS, EscritorNegocioJdbc.LIGAR_REGRA),
                banco.sqls);
        verify(banco.conexao).createArrayOf("varchar", new Object[] {"VALOR_ALTO", "CICLO"});
        PreparedStatement upsert = banco.preparados.get(EscritorNegocioJdbc.GRAVAR_DECISAO);
        verify(upsert).setLong(1, 7L);
        verify(upsert).setObject(2, 70);
        verify(upsert).setObject(3, "BLOQUEAR");
        verify(upsert).setObject(4, OffsetDateTime.ofInstant(T, ZoneOffset.UTC));
        verify(banco.preparados.get(EscritorNegocioJdbc.DESLIGAR_REGRAS)).setLong(1, 7L);
        PreparedStatement ligar = banco.preparados.get(EscritorNegocioJdbc.LIGAR_REGRA);
        verify(ligar, times(2)).addBatch();
        verify(ligar).setLong(2, 5L);
        verify(ligar).setLong(2, 6L);
        verify(ligar).executeBatch();
        verify(banco.conexao).commit();
        verify(banco.conexao, never()).rollback();
    }

    @Test
    void decisao_sem_regras_ou_so_com_tempo_esgotado_apaga_as_ligacoes_sem_consultar_o_catalogo() throws SQLException {
        for (String[] regras : List.of(new String[0], new String[] {"TEMPO_ESGOTADO"})) {
            Banco banco = new Banco(null, 1);
            EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

            assertEquals(ResultadoAplicacao.APLICADO, escritor.aplicar(decisao(Acao.INSERIR, regras)).resultado());
            assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_PAI, EscritorNegocioJdbc.GRAVAR_DECISAO,
                    EscritorNegocioJdbc.DESLIGAR_REGRAS), banco.sqls);
            verify(banco.conexao).commit();
        }
    }

    @Test
    void decisao_nao_mais_recente_que_a_gravada_e_obsoleta_com_rollback() throws SQLException {
        Banco banco = new Banco(null, 0); // o ON CONFLICT ... WHERE não altera nenhuma linha
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, null),
                escritor.aplicar(decisao(Acao.INSERIR, "NAO_EXISTE")));
        assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_PAI, EscritorNegocioJdbc.GRAVAR_DECISAO), banco.sqls,
                "evento obsoleto não consulta as regras nem mexe nas ligações");
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).commit();
    }

    @Test
    void regra_fora_do_catalogo_desfaz_tudo_e_mantem_a_conexao() throws SQLException {
        Banco banco = new Banco(null, 1);
        banco.catalogo.put("VALOR_ALTO", 5L);
        Fornecedor fornecedor = new Fornecedor(banco.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);

        RegraDesconhecidaException erro = assertThrows(RegraDesconhecidaException.class,
                () -> escritor.aplicar(decisao(Acao.INSERIR, "NOVA", "VALOR_ALTO", "TEMPO_ESGOTADO", "OUTRA")));

        assertEquals(List.of("NOVA", "OUTRA"), erro.codigos());
        assertEquals(TRANSACAO, erro.transactionId());
        assertFalse(banco.sqls.contains(EscritorNegocioJdbc.DESLIGAR_REGRAS));
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).commit();
        verify(banco.conexao, never()).close();
        verify(banco.conexao).setAutoCommit(true);
        escritor.aplicar(decisao(Acao.INSERIR));
        assertEquals(1, fornecedor.chamadas);
    }

    @Test
    void decisao_de_transacao_nao_sincronizada_e_transitoria_com_rollback() throws SQLException {
        Banco banco = new Banco(null, 1);
        banco.paiMapeado = false;
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        EntidadeNaoSincronizadaException erro = assertThrows(EntidadeNaoSincronizadaException.class,
                () -> escritor.aplicar(decisao(Acao.INSERIR, "VALOR_ALTO")));

        assertEquals("Transaction", erro.entityType());
        assertEquals(TRANSACAO, erro.id());
        assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_PAI), banco.sqls);
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).prepareStatement(EscritorNegocioJdbc.INSERIR_MAPEAMENTO);
    }

    @Test
    void decisao_so_aceita_inserir_e_falha_de_sql_no_upsert_vira_restricao() throws SQLException {
        Banco banco = new Banco(null, 1);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));
        for (Acao acao : List.of(Acao.ATUALIZAR, Acao.EXCLUIR)) {
            assertThrows(IllegalArgumentException.class, () -> escritor.aplicar(decisao(acao)));
        }
        when(banco.conexao.prepareStatement(EscritorNegocioJdbc.GRAVAR_DECISAO))
                .thenThrow(new SQLException("violates foreign key constraint", "23503"));
        assertEquals("23503", assertThrows(RestricaoNegocioException.class,
                () -> escritor.aplicar(decisao(Acao.INSERIR))).sqlState());
        verify(banco.conexao, times(3)).rollback();
        verify(banco.conexao, never()).commit();
        verify(banco.conexao, never()).createArrayOf(anyString(), any());
    }

    @Test
    void insercao_de_cliente_grava_endereco_cliente_e_mapeamento_e_faz_commit() throws SQLException {
        Banco banco = new Banco(null, 1);
        Fornecedor fornecedor = new Fornecedor(banco.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);

        EscritorNegocio.Resultado r = escritor.aplicar(clienteNovo(Acao.INSERIR));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.APLICADO, 101L), r);
        assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_MAPEAMENTO,
                "INSERT INTO address (street, zip_code) VALUES (?, ?) RETURNING id",
                "INSERT INTO customer (name, created_at, address_id) VALUES (?, ?, ?) RETURNING id",
                EscritorNegocioJdbc.INSERIR_MAPEAMENTO), banco.sqls);
        verify(banco.conexao).setAutoCommit(false);
        verify(banco.conexao).commit();
        verify(banco.conexao, never()).rollback();
        verify(banco.conexao).setAutoCommit(true);

        escritor.aplicar(conta(Acao.INSERIR));
        assertEquals(1, fornecedor.chamadas, "conexão reaproveitada");
        assertTrue(banco.sqls.contains("INSERT INTO account (number, customer_id) VALUES (?, ?) RETURNING id"));
    }

    @Test
    void evento_mais_antigo_faz_rollback_e_devolve_obsoleto_com_o_pg_id() throws SQLException {
        Banco banco = new Banco("Customer", 0); // MARCAR_APLICADO altera 0 linhas
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertEquals(new EscritorNegocio.Resultado(ResultadoAplicacao.OBSOLETO, 15L),
                escritor.aplicar(clienteNovo(Acao.ATUALIZAR)));
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).commit();
        assertEquals(List.of(EscritorNegocioJdbc.BUSCAR_MAPEAMENTO, EscritorNegocioJdbc.MARCAR_APLICADO), banco.sqls);
    }

    @Test
    void atualizacao_e_exclusao_de_entidade_mapeada() throws SQLException {
        Banco banco = new Banco("Account", 1);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertEquals(ResultadoAplicacao.APLICADO, escritor.aplicar(conta(Acao.ATUALIZAR)).resultado());
        assertTrue(banco.sqls.contains("UPDATE account SET number = ?, customer_id = ? WHERE id = ?"), banco.sqls.toString());
        assertEquals(ResultadoAplicacao.APLICADO, escritor.aplicar(conta(Acao.EXCLUIR)).resultado());
        assertTrue(banco.sqls.contains("DELETE FROM account WHERE id = ?"));
    }

    @Test
    void uuid_mapeado_para_outra_entidade_e_dado_invalido_com_rollback() throws SQLException {
        Banco banco = new Banco("Account", 1);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertThrows(DadoInvalidoException.class, () -> escritor.aplicar(clienteNovo(Acao.ATUALIZAR)));
        verify(banco.conexao).rollback();
        verify(banco.conexao).setAutoCommit(true);
    }

    @Test
    void entidade_sem_tabela_e_erro_de_programacao() throws SQLException {
        Banco banco = new Banco(null, 1);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));
        EscritaNegocio card = new EscritaNegocio("Card", Acao.INSERIR, UUID.randomUUID(), T, null, null, null);

        assertThrows(IllegalArgumentException.class, () -> escritor.aplicar(card));
        verify(banco.conexao).rollback();
    }

    @Test
    void violacao_de_restricao_vira_restricao_negocio_e_mantem_a_conexao() throws SQLException {
        Banco banco = new Banco(null, 1);
        when(banco.conexao.prepareStatement(EscritorNegocioJdbc.INSERIR_MAPEAMENTO))
                .thenThrow(new SQLException("duplicate key value", "23505"));
        Fornecedor fornecedor = new Fornecedor(banco.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);

        RestricaoNegocioException erro = assertThrows(RestricaoNegocioException.class,
                () -> escritor.aplicar(clienteNovo(Acao.INSERIR)));

        assertEquals("23505", erro.sqlState());
        assertTrue(erro.getMessage().contains("SQLState 23505"), erro.getMessage());
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).close();
        assertEquals(ResultadoAplicacao.OBSOLETO, escritor.aplicar(conta(Acao.EXCLUIR)).resultado());
        assertEquals(1, fornecedor.chamadas);
    }

    @Test
    void outra_falha_de_sql_vira_negocio_exception_e_descarta_a_conexao() throws SQLException {
        Connection quebrada = mock(Connection.class);
        when(quebrada.prepareStatement(anyString())).thenThrow(new SQLException("connection reset", "08006"));
        doThrow(new SQLException("já fechada")).when(quebrada).close();
        Banco boa = new Banco(null, 1);
        Fornecedor fornecedor = new Fornecedor(quebrada, boa.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);

        NegocioException erro = assertThrows(NegocioException.class, () -> escritor.aplicar(conta(Acao.INSERIR)));
        assertFalse(erro instanceof RestricaoNegocioException);
        verify(quebrada).rollback();
        verify(quebrada).close();

        assertEquals(ResultadoAplicacao.APLICADO, escritor.aplicar(conta(Acao.INSERIR)).resultado());
        assertEquals(2, fornecedor.chamadas);
    }

    @Test
    void rollback_que_falha_descarta_a_conexao_sem_reativar_o_auto_commit() throws SQLException {
        Banco banco = new Banco("Account", 1);
        doThrow(new SQLException("rollback falhou")).when(banco.conexao).rollback();
        Fornecedor fornecedor = new Fornecedor(banco.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);

        assertThrows(DadoInvalidoException.class, () -> escritor.aplicar(clienteNovo(Acao.ATUALIZAR)));

        verify(banco.conexao, never()).setAutoCommit(true);
        verify(banco.conexao).close();
    }

    @Test
    void falha_ao_reativar_o_auto_commit_descarta_a_conexao() throws SQLException {
        Banco banco = new Banco(null, 1);
        doThrow(new SQLException("sem conexão")).when(banco.conexao).setAutoCommit(true);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertEquals(ResultadoAplicacao.APLICADO, escritor.aplicar(conta(Acao.INSERIR)).resultado());
        verify(banco.conexao).close();
    }

    @Test
    void conexao_invalida_e_trocada_e_fornecedor_nulo_e_erro() throws SQLException {
        Banco velha = new Banco(null, 1);
        Banco nova = new Banco(null, 1);
        Fornecedor fornecedor = new Fornecedor(velha.conexao, nova.conexao);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(fornecedor);
        escritor.aplicar(conta(Acao.INSERIR));
        when(velha.conexao.isValid(anyInt())).thenThrow(new SQLException("caiu"));

        escritor.aplicar(conta(Acao.INSERIR));

        verify(velha.conexao).close();
        assertEquals(2, fornecedor.chamadas);
        assertThrows(NegocioException.class, () -> new EscritorNegocioJdbc(() -> null).aplicar(conta(Acao.INSERIR)));
    }

    @Test
    void depois_de_fechado_recusa_operacoes_e_fechar_de_novo_nao_falha() throws SQLException {
        Banco banco = new Banco(null, 1);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));
        escritor.aplicar(conta(Acao.INSERIR));

        escritor.close();
        escritor.close();

        verify(banco.conexao).close();
        NegocioException erro = assertThrows(NegocioException.class, () -> escritor.aplicar(conta(Acao.INSERIR)));
        assertTrue(erro.getMessage().contains("fechado"), erro.getMessage());
        assertThrows(NullPointerException.class, () -> escritor.aplicar(null));
    }

    @Test
    void com_driver_manager_so_conecta_no_primeiro_uso_e_falha_vira_negocio_exception() {
        EscritorNegocioJdbc escritor = EscritorNegocioJdbc.comDriverManager("jdbc:nenhum://x", "u", "s");
        NegocioException erro = assertThrows(NegocioException.class, () -> escritor.aplicar(conta(Acao.INSERIR)));
        assertTrue(erro.getMessage().contains("Não foi possível conectar"), erro.getMessage());
        escritor.close();
    }

    @Test
    void insert_sem_id_devolvido_e_erro() throws SQLException {
        Banco banco = new Banco(null, 1);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet vazio = mock(ResultSet.class);
        when(ps.executeQuery()).thenReturn(vazio);
        when(banco.conexao.prepareStatement("INSERT INTO device (fingerprint) VALUES (?) RETURNING id")).thenReturn(ps);
        EscritorNegocioJdbc escritor = new EscritorNegocioJdbc(new Fornecedor(banco.conexao));

        assertThrows(NegocioException.class, () -> escritor.aplicar(new EscritaNegocio("Device", Acao.INSERIR,
                UUID.randomUUID(), T, Map.of("fingerprint", "x"), null, null)));
        verify(banco.conexao).rollback();
        verify(banco.conexao, never()).commit();
    }

    @Test
    void sql_gerado_e_classificacao_de_restricao() {
        assertEquals("INSERT INTO device (fingerprint, os) VALUES (?, ?) RETURNING id",
                EscritorNegocioJdbc.sqlInsert("device", List.of("fingerprint", "os")));
        assertEquals("UPDATE device SET fingerprint = ?, os = ? WHERE id = ?",
                EscritorNegocioJdbc.sqlUpdate("device", List.of("fingerprint", "os")));
        assertTrue(EscritorNegocioJdbc.restricao(new SQLException("fk", "23503")));
        assertFalse(EscritorNegocioJdbc.restricao(new SQLException("rede", "08006")));
        assertFalse(EscritorNegocioJdbc.restricao(new SQLException("sem estado")));
        assertNull(EscritorNegocioJdbc.TABELAS.get("AccountDevice"));
    }
}
