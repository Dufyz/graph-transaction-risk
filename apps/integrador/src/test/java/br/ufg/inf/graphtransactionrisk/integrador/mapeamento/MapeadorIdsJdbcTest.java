package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class MapeadorIdsJdbcTest {

    private static final UUID EXISTENTE = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    private static final UUID GERADO = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant MOMENTO = Instant.parse("2026-11-27T14:03:22Z");

    private final Connection conexao = mock(Connection.class);
    private final PreparedStatement selecionar = mock(PreparedStatement.class);
    private final PreparedStatement inserir = mock(PreparedStatement.class);
    private final PreparedStatement marcar = mock(PreparedStatement.class);
    private final ResultSet vazio = mock(ResultSet.class);
    private final ResultSet comLinha = mock(ResultSet.class);
    private MapeadorIdsJdbc mapeador;

    @BeforeEach
    void preparar() throws SQLException {
        when(conexao.prepareStatement(MapeadorIdsJdbc.SELECIONAR)).thenReturn(selecionar);
        when(conexao.prepareStatement(MapeadorIdsJdbc.INSERIR)).thenReturn(inserir);
        when(conexao.prepareStatement(MapeadorIdsJdbc.MARCAR_APLICADO)).thenReturn(marcar);
        when(vazio.next()).thenReturn(false);
        when(comLinha.next()).thenReturn(true);
        when(comLinha.getObject(1, UUID.class)).thenReturn(EXISTENTE);
        when(conexao.isValid(anyInt())).thenReturn(true);
        mapeador = new MapeadorIdsJdbc(() -> conexao, () -> GERADO);
    }

    @Test
    void resolver_devolve_o_existente_sem_inserir() throws SQLException {
        when(selecionar.executeQuery()).thenReturn(comLinha);

        assertEquals(EXISTENTE, mapeador.resolverOuCriar("Account", 42));

        verify(selecionar).setString(1, "Account");
        verify(selecionar).setLong(2, 42);
        verify(conexao, never()).prepareStatement(MapeadorIdsJdbc.INSERIR);
        verify(comLinha).close();
        verify(selecionar).close();
        verify(conexao, never()).close(); // a conexão é reaproveitada
    }

    @Test
    void resolver_cria_quando_nao_existe() throws SQLException {
        ResultSet criado = mock(ResultSet.class);
        when(criado.next()).thenReturn(true);
        when(criado.getObject(1, UUID.class)).thenReturn(GERADO);
        when(selecionar.executeQuery()).thenReturn(vazio, criado);
        when(inserir.executeUpdate()).thenReturn(1);

        assertEquals(GERADO, mapeador.resolverOuCriar("Customer", 7));

        verify(inserir).setObject(1, GERADO);
        verify(inserir).setString(2, "Customer");
        verify(inserir).setLong(3, 7);
        verify(inserir).close();
        verify(conexao, never()).close();
    }

    @Test
    void resolver_com_conflito_devolve_o_uuid_de_quem_inseriu_primeiro() throws SQLException {
        // outro processo inseriu entre o SELECT e o INSERT: ON CONFLICT DO NOTHING afeta 0 linhas
        when(selecionar.executeQuery()).thenReturn(vazio, comLinha);
        when(inserir.executeUpdate()).thenReturn(0);

        assertEquals(EXISTENTE, mapeador.resolverOuCriar("Customer", 7));
        assertTrue(MapeadorIdsJdbc.INSERIR.contains("ON CONFLICT DO NOTHING"));
    }

    @Test
    void resolver_sem_linha_apos_inserir_falha_com_mensagem_clara() throws SQLException {
        when(selecionar.executeQuery()).thenReturn(vazio, vazio);

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class,
                () -> mapeador.resolverOuCriar("Device", 13));
        assertTrue(e.getMessage().contains("Device pgId=13"), e.getMessage());
        verify(conexao, never()).close(); // não foi erro de SQL: a conexão continua boa
    }

    @Test
    void buscar_nao_cria() throws SQLException {
        when(selecionar.executeQuery()).thenReturn(comLinha, vazio);

        assertEquals(Optional.of(EXISTENTE), mapeador.buscar("Account", 42));
        assertEquals(Optional.empty(), mapeador.buscar("Account", 43));
        verify(conexao, never()).prepareStatement(MapeadorIdsJdbc.INSERIR);
    }

    @Test
    void sql_exception_vira_mapeamento_ids_exception_e_fecha_a_conexao() throws SQLException {
        SQLException causa = new SQLException("relation integracao.id_mapping does not exist");
        when(selecionar.executeQuery()).thenThrow(causa);

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class, () -> mapeador.buscar("Account", 42));
        assertSame(causa, e.getCause());
        assertTrue(e.getMessage().contains("Account pgId=42") && e.getMessage().contains("does not exist"),
                e.getMessage());
        verify(selecionar).close();
        verify(conexao).close();

        assertThrows(MapeamentoIdsException.class, () -> mapeador.resolverOuCriar("Account", 42));
    }

    @Test
    void aplicar_evento_mais_recente_marca_escreve_e_confirma() throws SQLException {
        when(marcar.executeUpdate()).thenReturn(1);
        AtomicBoolean escreveu = new AtomicBoolean();

        assertEquals(ResultadoAplicacao.APLICADO,
                mapeador.aplicarSeMaisRecente("Customer", 7, MOMENTO, () -> escreveu.set(true)));

        assertTrue(escreveu.get());
        OffsetDateTime utc = OffsetDateTime.ofInstant(MOMENTO, ZoneOffset.UTC);
        verify(marcar).setObject(1, utc);
        verify(marcar).setString(2, "Customer");
        verify(marcar).setLong(3, 7);
        verify(marcar).setObject(4, utc);
        InOrder ordem = inOrder(conexao, marcar);
        ordem.verify(conexao).setAutoCommit(false);
        ordem.verify(marcar).executeUpdate();
        ordem.verify(conexao).commit();
        ordem.verify(conexao).setAutoCommit(true);
        verify(conexao, never()).close();
        verify(conexao, never()).rollback();
        assertTrue(MapeadorIdsJdbc.MARCAR_APLICADO.contains("last_occurred_at IS NULL OR last_occurred_at < ?"));
    }

    @Test
    void aplicar_evento_obsoleto_nao_escreve_e_desfaz() throws SQLException {
        when(marcar.executeUpdate()).thenReturn(0);
        AtomicBoolean escreveu = new AtomicBoolean();

        assertEquals(ResultadoAplicacao.OBSOLETO,
                mapeador.aplicarSeMaisRecente("Customer", 7, MOMENTO, () -> escreveu.set(true)));

        assertTrue(!escreveu.get());
        verify(conexao).rollback();
        verify(conexao, never()).commit();
        verify(conexao).setAutoCommit(true);
        verify(conexao, never()).close();
    }

    @Test
    void falha_na_escrita_desfaz_a_marcacao_e_propaga_a_mesma_excecao() throws SQLException {
        when(marcar.executeUpdate()).thenReturn(1);
        IllegalStateException falha = new IllegalStateException("Neo4j fora do ar");

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> mapeador.aplicarSeMaisRecente("Customer", 7, MOMENTO, () -> { throw falha; }));

        assertSame(falha, e);
        verify(conexao).rollback();
        verify(conexao, never()).commit();
        verify(conexao).setAutoCommit(true);
        verify(conexao, never()).close();
    }

    @Test
    void falha_no_update_desfaz_mesmo_se_o_rollback_falhar() throws SQLException {
        when(marcar.executeUpdate()).thenThrow(new SQLException("deadlock"));
        doThrow(new SQLException("conexão perdida")).when(conexao).rollback();

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 42, MOMENTO, () -> { }));

        assertTrue(e.getMessage().contains("deadlock"), e.getMessage());
        verify(conexao).close();
    }

    @Test
    void aplicar_exige_data_e_escrita() {
        assertThrows(NullPointerException.class, () -> mapeador.aplicarSeMaisRecente("A", 1, null, () -> { }));
        assertThrows(NullPointerException.class, () -> mapeador.aplicarSeMaisRecente("A", 1, MOMENTO, null));
    }

    @Test
    void garantir_esquema_executa_o_script_de_schema_integracao() throws SQLException {
        Statement st = mock(Statement.class);
        when(conexao.createStatement()).thenReturn(st);

        mapeador.garantirEsquema();

        verify(st).execute(MapeadorIdsJdbc.lerScript());
        assertTrue(MapeadorIdsJdbc.lerScript().contains("CREATE TABLE IF NOT EXISTS integracao.id_mapping"));
        assertTrue(MapeadorIdsJdbc.lerScript().contains("last_occurred_at"));
        verify(st).close();
        verify(conexao, never()).close();
    }

    @Test
    void garantir_esquema_com_falha_de_sql() throws SQLException {
        Statement st = mock(Statement.class);
        when(conexao.createStatement()).thenReturn(st);
        when(st.execute(anyString())).thenThrow(new SQLException("permission denied for database"));

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class, mapeador::garantirEsquema);
        assertTrue(e.getMessage().contains("permission denied"), e.getMessage());
    }

    @Test
    void fornecedor_que_devolve_null_e_erro_claro() {
        MapeadorIdsJdbc semConexao = new MapeadorIdsJdbc(() -> null);
        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class, () -> semConexao.buscar("A", 1));
        assertTrue(e.getMessage().contains("null"));
    }

    @Test
    void driver_manager_sem_postgres_falha_com_mensagem_clara() {
        // porta 1 em localhost: conexão recusada, sem depender de serviço externo
        MapeadorIdsJdbc semBanco = MapeadorIdsJdbc.comDriverManager("jdbc:postgresql://127.0.0.1:1/risco", "u", "s");

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class, () -> semBanco.buscar("Account", 1));
        assertTrue(e.getMessage().contains("Não foi possível conectar ao PostgreSQL"), e.getMessage());
    }

    @Test
    void construtor_exige_fornecedor() {
        assertThrows(NullPointerException.class, () -> new MapeadorIdsJdbc(null));
        assertThrows(NullPointerException.class, () -> new MapeadorIdsJdbc(() -> conexao, null));
    }

    @Test
    void excecao_com_mensagem_simples() {
        assertEquals("x", new MapeamentoIdsException("x").getMessage());
    }
}
