package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** {@link RepositorioEventosProcessadosJdbc} com JDBC simulado (Mockito), sem PostgreSQL. */
class RepositorioEventosProcessadosJdbcTest {

    private static final UUID EVENTO = UUID.fromString("7d444840-9dc0-11d1-b245-5ffdce74fad2");

    /** Fornecedor que entrega as conexões da fila, na ordem, e conta as chamadas. */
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

    /** Conexão válida em que o SELECT acha (ou não) a linha e o INSERT altera {@code inseridas} linhas. */
    private static Connection conexao(boolean existe, int inseridas) throws SQLException {
        Connection c = mock(Connection.class);
        when(c.isClosed()).thenReturn(false);
        when(c.isValid(anyInt())).thenReturn(true);
        when(c.prepareStatement(anyString())).thenAnswer(inv -> {
            PreparedStatement ps = mock(PreparedStatement.class);
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(existe);
            when(ps.executeQuery()).thenReturn(rs);
            when(ps.executeUpdate()).thenReturn(inseridas);
            return ps;
        });
        return c;
    }

    private static Connection conexaoQueFalha() throws SQLException {
        Connection c = mock(Connection.class);
        when(c.prepareStatement(anyString())).thenThrow(new SQLException("relation does not exist"));
        return c;
    }

    @Test
    void ja_processado_consulta_pelo_event_id() throws SQLException {
        Connection c = conexao(true, 0);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.prepareStatement(RepositorioEventosProcessadosJdbc.SELECIONAR)).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true, false);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(new Fornecedor(c));

        assertTrue(repo.jaProcessado(EVENTO));
        assertFalse(repo.jaProcessado(EVENTO));
        verify(ps, times(2)).setObject(1, EVENTO);
        verify(ps, times(2)).close();
        verify(rs, times(2)).close();
    }

    @Test
    void ja_processado_falso_quando_nao_ha_linha() throws SQLException {
        assertFalse(new RepositorioEventosProcessadosJdbc(new Fornecedor(conexao(false, 0))).jaProcessado(EVENTO));
    }

    @Test
    void registrar_insere_com_on_conflict_e_devolve_true() throws SQLException {
        Connection c = conexao(false, 1);
        PreparedStatement ps = mock(PreparedStatement.class);
        when(c.prepareStatement(RepositorioEventosProcessadosJdbc.INSERIR)).thenReturn(ps);
        when(ps.executeUpdate()).thenReturn(1);

        assertTrue(new RepositorioEventosProcessadosJdbc(new Fornecedor(c)).registrar(EVENTO));
        verify(ps).setObject(1, EVENTO);
        verify(ps).close();
        assertTrue(RepositorioEventosProcessadosJdbc.INSERIR.contains("ON CONFLICT DO NOTHING"));
    }

    @Test
    void registrar_devolve_false_no_conflito_sem_erro() throws SQLException {
        assertFalse(new RepositorioEventosProcessadosJdbc(new Fornecedor(conexao(false, 0))).registrar(EVENTO));
    }

    @Test
    void operacoes_seguidas_reaproveitam_uma_conexao_e_revalidam_a_partir_da_segunda() throws SQLException {
        Connection c = conexao(false, 1);
        Fornecedor fornecedor = new Fornecedor(c);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(fornecedor);

        repo.jaProcessado(EVENTO);
        verify(c, never()).isValid(anyInt());
        for (int i = 0; i < 50; i++) {
            repo.jaProcessado(EVENTO);
            repo.registrar(EVENTO);
        }

        assertEquals(1, fornecedor.chamadas);
        verify(c, times(100)).isValid(RepositorioEventosProcessadosJdbc.TEMPO_VALIDACAO_SEGUNDOS);
        verify(c, never()).close();
    }

    @Test
    void conexao_invalida_ou_fechada_e_substituida() throws SQLException {
        Connection invalida = conexao(false, 1);
        when(invalida.isValid(anyInt())).thenReturn(false);
        Connection fechada = conexao(false, 1);
        when(fechada.isClosed()).thenReturn(true);
        Connection boa = conexao(true, 1);
        Fornecedor fornecedor = new Fornecedor(invalida, fechada, boa);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(fornecedor);

        repo.jaProcessado(EVENTO);  // abre "invalida"
        repo.jaProcessado(EVENTO);  // "invalida" reprovada: abre "fechada"
        assertTrue(repo.jaProcessado(EVENTO)); // "fechada" reprovada: abre "boa"

        assertEquals(3, fornecedor.chamadas);
        verify(invalida).close();
        verify(fechada).close();
        verify(boa, never()).close();
    }

    @Test
    void is_valid_que_lanca_conta_como_invalida() throws SQLException {
        Connection quebrada = conexao(false, 1);
        when(quebrada.isValid(anyInt())).thenThrow(new SQLException("socket fechado"));
        Connection boa = conexao(false, 1);
        Fornecedor fornecedor = new Fornecedor(quebrada, boa);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(fornecedor);

        repo.registrar(EVENTO);
        repo.registrar(EVENTO);

        assertEquals(2, fornecedor.chamadas);
        verify(quebrada).close();
    }

    @Test
    void sql_exception_descarta_a_conexao_vira_excecao_clara_e_a_proxima_operacao_abre_outra() throws SQLException {
        Connection ruim = conexaoQueFalha();
        Connection boa = conexao(true, 1);
        Fornecedor fornecedor = new Fornecedor(ruim, boa);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(fornecedor);

        EventosProcessadosException consulta = assertThrows(EventosProcessadosException.class,
                () -> repo.jaProcessado(EVENTO));
        assertTrue(consulta.getMessage().contains("consultar o eventId " + EVENTO), consulta.getMessage());
        assertTrue(consulta.getMessage().contains("integracao.processed_event"), consulta.getMessage());
        assertTrue(consulta.getMessage().contains("relation does not exist"), consulta.getMessage());
        assertTrue(consulta.getCause() instanceof SQLException);
        verify(ruim).close();

        assertTrue(repo.jaProcessado(EVENTO));
        assertEquals(2, fornecedor.chamadas);
    }

    @Test
    void falha_no_registro_tambem_vira_excecao_clara() throws SQLException {
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(new Fornecedor(conexaoQueFalha()));

        EventosProcessadosException e = assertThrows(EventosProcessadosException.class, () -> repo.registrar(EVENTO));
        assertTrue(e.getMessage().contains("registrar o eventId " + EVENTO), e.getMessage());
    }

    @Test
    void falha_ao_fechar_conexao_descartada_nao_mascara_o_erro_original() throws SQLException {
        Connection ruim = conexaoQueFalha();
        doThrow(new SQLException("já fechada")).when(ruim).close();
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(new Fornecedor(ruim));

        EventosProcessadosException e = assertThrows(EventosProcessadosException.class, () -> repo.registrar(EVENTO));
        assertTrue(e.getMessage().contains("relation does not exist"), e.getMessage());
    }

    @Test
    void close_e_idempotente_fecha_a_conexao_uma_vez_e_bloqueia_novas_operacoes() throws SQLException {
        Connection c = conexao(false, 1);
        Fornecedor fornecedor = new Fornecedor(c);
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(fornecedor);
        repo.jaProcessado(EVENTO);

        repo.close();
        assertDoesNotThrow(repo::close);

        verify(c, times(1)).close();
        EventosProcessadosException e = assertThrows(EventosProcessadosException.class, () -> repo.registrar(EVENTO));
        assertTrue(e.getMessage().contains("fechado"), e.getMessage());
        assertEquals(1, fornecedor.chamadas, "não reabre depois do close");
    }

    @Test
    void close_sem_conexao_aberta_nao_falha() {
        assertDoesNotThrow(() -> new RepositorioEventosProcessadosJdbc(() -> {
            throw new AssertionError("não deveria abrir conexão");
        }).close());
    }

    @Test
    void fornecedor_que_devolve_null_e_erro_claro() {
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(() -> null);
        EventosProcessadosException e = assertThrows(EventosProcessadosException.class, () -> repo.jaProcessado(EVENTO));
        assertTrue(e.getMessage().contains("null"), e.getMessage());
    }

    @Test
    void falha_do_fornecedor_e_propagada() {
        EventosProcessadosException falha = new EventosProcessadosException("PostgreSQL fora do ar");
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(() -> {
            throw falha;
        });
        assertSame(falha, assertThrows(EventosProcessadosException.class, () -> repo.registrar(EVENTO)));
    }

    @Test
    void com_driver_manager_sem_servidor_falha_com_mensagem_clara_na_primeira_operacao() {
        // porta 1 em localhost: conexão recusada, sem depender de serviço externo
        String url = "jdbc:postgresql://127.0.0.1:1/risco";
        try (RepositorioEventosProcessadosJdbc repo = RepositorioEventosProcessadosJdbc.comDriverManager(url, "u", "s")) {
            EventosProcessadosException e = assertThrows(EventosProcessadosException.class,
                    () -> repo.jaProcessado(EVENTO));
            assertTrue(e.getMessage().contains("Não foi possível conectar ao PostgreSQL em " + url), e.getMessage());
            assertTrue(e.getCause() instanceof SQLException);
        }
    }

    @Test
    void argumentos_obrigatorios() {
        assertThrows(NullPointerException.class, () -> new RepositorioEventosProcessadosJdbc(null));
        RepositorioEventosProcessadosJdbc repo = new RepositorioEventosProcessadosJdbc(() -> {
            throw new AssertionError("não deveria abrir conexão");
        });
        assertThrows(NullPointerException.class, () -> repo.jaProcessado(null));
        assertThrows(NullPointerException.class, () -> repo.registrar(null));
    }
}
