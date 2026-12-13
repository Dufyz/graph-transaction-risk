package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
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

/** {@link RepositorioDeadLetterJdbc} com JDBC simulado (Mockito): conexão, erros e fechamento. */
class RepositorioDeadLetterJdbcTest {

    private static final DeadLetter.Nova NOVA = new DeadLetter.Nova("spd.pg.events", UUID.randomUUID(),
            "customer.created", "Customer", StatusDeadLetter.PENDENTE, "erro", 4, "{}");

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

    /** Conexão válida: o INSERT devolve o id 7 e os UPDATEs alteram {@code alteradas} linhas. */
    private static Connection conexao(int alteradas) throws SQLException {
        Connection c = mock(Connection.class);
        when(c.isClosed()).thenReturn(false);
        when(c.isValid(anyInt())).thenReturn(true);
        when(c.prepareStatement(anyString())).thenAnswer(inv -> {
            PreparedStatement ps = mock(PreparedStatement.class);
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(true, false);
            when(rs.getLong(1)).thenReturn(7L);
            when(ps.executeQuery()).thenReturn(rs);
            when(ps.executeUpdate()).thenReturn(alteradas);
            return ps;
        });
        return c;
    }

    private static Connection conexaoQueFalha() throws SQLException {
        Connection c = mock(Connection.class);
        when(c.prepareStatement(anyString())).thenThrow(new SQLException("relation does not exist"));
        doThrow(new SQLException("já fechada")).when(c).close();
        return c;
    }

    @Test
    void registrar_devolve_o_id_gerado_e_reaproveita_a_conexao() throws SQLException {
        Fornecedor fornecedor = new Fornecedor(conexao(1));
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(fornecedor);

        assertEquals(7L, repo.registrar(NOVA));
        assertEquals(7L, repo.registrar(NOVA));
        repo.marcarReprocessado(7);
        repo.registrarFalhaReprocesso(7, StatusDeadLetter.PENDENTE, "de novo");

        assertEquals(1, fornecedor.chamadas);
        assertTrue(RepositorioDeadLetterJdbc.INSERIR.contains("RETURNING id"));
        assertTrue(RepositorioDeadLetterJdbc.REGISTRAR_FALHA.contains("reprocessos = reprocessos + 1"));
    }

    @Test
    void insert_sem_linha_devolvida_e_erro() throws SQLException {
        Connection c = conexao(1);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet vazio = mock(ResultSet.class);
        when(c.prepareStatement(RepositorioDeadLetterJdbc.INSERIR)).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(vazio);

        assertThrows(DeadLetterException.class, () -> new RepositorioDeadLetterJdbc(new Fornecedor(c)).registrar(NOVA));
    }

    @Test
    void update_de_linha_inexistente_e_erro() throws SQLException {
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(new Fornecedor(conexao(0)));

        assertTrue(assertThrows(DeadLetterException.class, () -> repo.marcarReprocessado(99))
                .getMessage().contains("99"));
        assertThrows(DeadLetterException.class, () -> repo.registrarFalhaReprocesso(99, StatusDeadLetter.PENDENTE, "x"));
    }

    @Test
    void cada_operacao_com_sql_exception_descarta_a_conexao_e_a_proxima_abre_outra() throws SQLException {
        Connection quebrada = conexaoQueFalha();
        Fornecedor fornecedor = new Fornecedor(quebrada, quebrada, quebrada, quebrada, conexao(1));
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(fornecedor);

        assertThrows(DeadLetterException.class, () -> repo.registrar(NOVA));
        assertThrows(DeadLetterException.class, () -> repo.pendentes(10));
        assertThrows(DeadLetterException.class, () -> repo.marcarReprocessado(1));
        assertTrue(assertThrows(DeadLetterException.class,
                () -> repo.registrarFalhaReprocesso(1, StatusDeadLetter.ABANDONADO, "x"))
                .getMessage().contains("relation does not exist"));
        assertEquals(7L, repo.registrar(NOVA));

        assertEquals(5, fornecedor.chamadas);
        verify(quebrada, times(4)).close();
    }

    @Test
    void conexao_invalida_e_trocada() throws SQLException {
        Connection invalida = conexao(1);
        Connection boa = conexao(1);
        Fornecedor fornecedor = new Fornecedor(invalida, boa);
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(fornecedor);
        repo.registrar(NOVA);
        when(invalida.isValid(anyInt())).thenThrow(new SQLException("rede"));

        repo.registrar(NOVA);

        verify(invalida).close();
        assertEquals(2, fornecedor.chamadas);
    }

    @Test
    void fechado_nao_reabre_e_close_e_idempotente() throws SQLException {
        Connection c = conexao(1);
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(new Fornecedor(c));
        repo.registrar(NOVA);

        repo.close();
        repo.close();

        verify(c, times(1)).close();
        assertThrows(DeadLetterException.class, () -> repo.pendentes(1));
    }

    @Test
    void fornecedor_que_devolve_null_e_erro() {
        assertThrows(DeadLetterException.class, () -> new RepositorioDeadLetterJdbc(() -> null).pendentes(1));
    }

    @Test
    void argumentos_invalidos() throws SQLException {
        RepositorioDeadLetterJdbc repo = new RepositorioDeadLetterJdbc(new Fornecedor(conexao(1)));
        assertThrows(IllegalArgumentException.class, () -> repo.pendentes(0));
        assertThrows(IllegalArgumentException.class,
                () -> repo.registrarFalhaReprocesso(1, StatusDeadLetter.REPROCESSADO, "x"));
        assertThrows(NullPointerException.class, () -> repo.registrarFalhaReprocesso(1, null, "x"));
        assertThrows(NullPointerException.class, () -> repo.registrarFalhaReprocesso(1, StatusDeadLetter.PENDENTE, null));
        assertThrows(NullPointerException.class, () -> repo.registrar(null));
        assertThrows(NullPointerException.class, () -> new RepositorioDeadLetterJdbc(null));
    }

    @Test
    void driver_manager_sem_postgres_vira_dead_letter_exception() {
        RepositorioDeadLetterJdbc repo = RepositorioDeadLetterJdbc.comDriverManager(
                "jdbc:postgresql://127.0.0.1:1/risco", "risco", "x");
        DeadLetterException erro = assertThrows(DeadLetterException.class, () -> repo.pendentes(1));
        assertTrue(erro.getMessage().contains("127.0.0.1:1"), erro.getMessage());
    }
}
