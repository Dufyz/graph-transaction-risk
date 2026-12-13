package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** Reuso, revalidação, descarte e fechamento da conexão do {@link MapeadorIdsJdbc}. */
class MapeadorIdsJdbcConexaoTest {

    private static final UUID EXISTENTE = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    private static final Instant MOMENTO = Instant.parse("2026-11-27T14:03:22Z");

    /** Fornecedor que entrega as conexões da fila, na ordem, e conta as chamadas. */
    private static final class Fornecedor implements Supplier<Connection> {
        private final Deque<Connection> fila = new ArrayDeque<>();
        private final AtomicInteger chamadas = new AtomicInteger();

        Fornecedor(Connection... conexoes) {
            fila.addAll(List.of(conexoes));
        }

        @Override
        public synchronized Connection get() {
            chamadas.incrementAndGet();
            return fila.size() > 1 ? fila.poll() : fila.peek();
        }

        int chamadas() {
            return chamadas.get();
        }
    }

    /** Conexão simulada: válida, SELECT devolve {@link #EXISTENTE} e UPDATE marca 1 linha. */
    private static Connection conexaoValida() throws SQLException {
        Connection c = mock(Connection.class);
        when(c.isClosed()).thenReturn(false);
        when(c.isValid(anyInt())).thenReturn(true);
        when(c.prepareStatement(anyString())).thenAnswer(inv -> {
            PreparedStatement ps = mock(PreparedStatement.class);
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(true);
            when(rs.getObject(1, UUID.class)).thenReturn(EXISTENTE);
            when(ps.executeQuery()).thenReturn(rs);
            when(ps.executeUpdate()).thenReturn(1);
            return ps;
        });
        return c;
    }

    @Test
    void n_operacoes_seguidas_pedem_uma_unica_conexao_ao_fornecedor() throws SQLException {
        Connection c = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(c);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);
        int eventos = 100;

        for (int i = 0; i < eventos; i++) {
            // um evento típico: 1 a 2 resoluções de ID e a aplicação com controle de ordem
            mapeador.resolverOuCriar("Customer", i);
            mapeador.resolverOuCriar("Account", i);
            mapeador.buscar("Device", i);
            mapeador.aplicarSeMaisRecente("Account", i, MOMENTO, () -> { });
        }

        assertEquals(1, fornecedor.chamadas(), "antes da correção eram 2 a 4 conexões por evento");
        verify(c, never()).close();
        verify(c, times(eventos)).commit();
        verify(c, times(eventos)).setAutoCommit(true);
    }

    @Test
    void a_primeira_operacao_abre_sem_validar_e_as_seguintes_revalidam() throws SQLException {
        Connection c = conexaoValida();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));

        mapeador.buscar("Account", 1);
        verify(c, never()).isValid(anyInt());

        mapeador.buscar("Account", 2);
        verify(c).isClosed();
        verify(c).isValid(MapeadorIdsJdbc.TEMPO_VALIDACAO_SEGUNDOS);
    }

    @Test
    void conexao_com_is_valid_falso_e_substituida() throws SQLException {
        Connection velha = conexaoValida();
        Connection nova = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(velha, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        mapeador.buscar("Account", 1);
        when(velha.isValid(anyInt())).thenReturn(false); // por exemplo, o PostgreSQL reiniciou
        mapeador.buscar("Account", 2);
        mapeador.buscar("Account", 3);

        assertEquals(2, fornecedor.chamadas());
        verify(velha).close();
        verify(nova, times(2)).prepareStatement(MapeadorIdsJdbc.SELECIONAR);
        verify(nova, never()).close();
    }

    @Test
    void conexao_fechada_e_substituida_sem_chamar_is_valid() throws SQLException {
        Connection velha = conexaoValida();
        Connection nova = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(velha, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        mapeador.buscar("Account", 1);
        when(velha.isClosed()).thenReturn(true);
        mapeador.resolverOuCriar("Account", 2);

        assertEquals(2, fornecedor.chamadas());
        verify(velha, never()).isValid(anyInt());
        verify(nova).prepareStatement(MapeadorIdsJdbc.SELECIONAR);
    }

    @Test
    void falha_ao_validar_conta_como_conexao_invalida() throws SQLException {
        Connection velha = conexaoValida();
        Connection nova = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(velha, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        mapeador.buscar("Account", 1);
        when(velha.isValid(anyInt())).thenThrow(new SQLException("socket fechado"));
        doThrow(new SQLException("já fechada")).when(velha).close(); // fechar em silêncio
        assertEquals(Optional.of(EXISTENTE), mapeador.buscar("Account", 2));

        assertEquals(2, fornecedor.chamadas());
    }

    @Test
    void sql_exception_descarta_a_conexao_e_a_operacao_seguinte_reabre() throws SQLException {
        Connection quebrada = conexaoValida();
        Connection nova = conexaoValida();
        SQLException causa = new SQLException("An I/O error occurred while sending to the backend");
        when(quebrada.prepareStatement(MapeadorIdsJdbc.SELECIONAR)).thenThrow(causa);
        Fornecedor fornecedor = new Fornecedor(quebrada, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class,
                () -> mapeador.resolverOuCriar("Customer", 7));
        assertSame(causa, e.getCause());
        verify(quebrada).close();

        assertEquals(EXISTENTE, mapeador.resolverOuCriar("Customer", 7));
        assertEquals(2, fornecedor.chamadas());
        verify(nova, never()).isValid(anyInt()); // recém-aberta: não precisa revalidar
    }

    @Test
    void sql_exception_no_esquema_tambem_descarta() throws SQLException {
        Connection quebrada = conexaoValida();
        Statement st = mock(Statement.class);
        when(quebrada.createStatement()).thenReturn(st);
        when(st.execute(anyString())).thenThrow(new SQLException("permission denied"));
        Connection nova = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(quebrada, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        assertThrows(MapeamentoIdsException.class, mapeador::garantirEsquema);
        verify(quebrada).close();
        mapeador.buscar("Account", 1);
        assertEquals(2, fornecedor.chamadas());
    }

    @Test
    void falha_do_fornecedor_propaga_e_a_proxima_operacao_tenta_de_novo() throws SQLException {
        Connection c = conexaoValida();
        AtomicInteger tentativas = new AtomicInteger();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(() -> {
            if (tentativas.incrementAndGet() == 1) {
                throw new MapeamentoIdsException("Não foi possível conectar ao PostgreSQL");
            }
            return c;
        });

        assertThrows(MapeamentoIdsException.class, () -> mapeador.buscar("Account", 1));
        assertEquals(Optional.of(EXISTENTE), mapeador.buscar("Account", 1));
        assertEquals(2, tentativas.get());
    }

    // --- transação de aplicarSeMaisRecente -------------------------------------------------------

    @Test
    void auto_commit_volta_a_true_apos_o_commit() throws SQLException {
        Connection c = conexaoValida();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));

        assertEquals(ResultadoAplicacao.APLICADO, mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }));

        InOrder ordem = inOrder(c);
        ordem.verify(c).setAutoCommit(false);
        ordem.verify(c).commit();
        ordem.verify(c).setAutoCommit(true);
    }

    @Test
    void auto_commit_volta_a_true_apos_o_rollback_do_evento_obsoleto() throws SQLException {
        Connection c = conexaoValida();
        PreparedStatement marcar = mock(PreparedStatement.class);
        when(marcar.executeUpdate()).thenReturn(0);
        when(c.prepareStatement(MapeadorIdsJdbc.MARCAR_APLICADO)).thenReturn(marcar);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));

        assertEquals(ResultadoAplicacao.OBSOLETO, mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }));

        InOrder ordem = inOrder(c);
        ordem.verify(c).setAutoCommit(false);
        ordem.verify(c).rollback();
        ordem.verify(c).setAutoCommit(true);
    }

    @Test
    void escrita_que_falha_desfaz_a_marcacao_reativa_o_auto_commit_e_mantem_a_conexao() throws SQLException {
        Connection c = conexaoValida();
        PreparedStatement marcar = mock(PreparedStatement.class);
        when(marcar.executeUpdate()).thenReturn(1);
        when(c.prepareStatement(MapeadorIdsJdbc.MARCAR_APLICADO)).thenReturn(marcar);
        Fornecedor fornecedor = new Fornecedor(c);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);
        RuntimeException neo4jFora = new IllegalStateException("Neo4j indisponível");

        assertSame(neo4jFora, assertThrows(IllegalStateException.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { throw neo4jFora; })));

        InOrder ordem = inOrder(c, marcar);
        ordem.verify(c).setAutoCommit(false);
        ordem.verify(marcar).executeUpdate();   // marcou last_occurred_at...
        ordem.verify(c).rollback();             // ...e desfez porque a escrita falhou
        ordem.verify(c).setAutoCommit(true);
        verify(c, never()).commit();
        verify(c, never()).close();

        // o mesmo evento, reentregue, volta a ser aplicado na mesma conexão
        assertEquals(ResultadoAplicacao.APLICADO, mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }));
        assertEquals(1, fornecedor.chamadas());
    }

    @Test
    void erro_grave_na_escrita_tambem_desfaz_antes_de_reativar_o_auto_commit() throws SQLException {
        Connection c = conexaoValida();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));
        Error grave = new StackOverflowError();

        assertSame(grave, assertThrows(StackOverflowError.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { throw grave; })));

        InOrder ordem = inOrder(c);
        ordem.verify(c).rollback();
        ordem.verify(c).setAutoCommit(true);
        verify(c, never()).commit();
    }

    @Test
    void sql_exception_na_transacao_desfaz_reativa_o_auto_commit_e_descarta() throws SQLException {
        Connection c = conexaoValida();
        Connection nova = conexaoValida();
        doThrow(new SQLException("could not serialize access")).when(c).commit();
        Fornecedor fornecedor = new Fornecedor(c, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }));
        assertTrue(e.getMessage().contains("last_occurred_at de Account pgId=1"), e.getMessage());

        InOrder ordem = inOrder(c);
        ordem.verify(c).rollback();
        ordem.verify(c).setAutoCommit(true); // não devolve a um pool com autoCommit desligado
        ordem.verify(c).close();
        mapeador.buscar("Account", 1);
        assertEquals(2, fornecedor.chamadas());
    }

    @Test
    void rollback_que_falha_descarta_sem_reativar_o_auto_commit() throws SQLException {
        Connection c = conexaoValida();
        Connection nova = conexaoValida();
        doThrow(new SQLException("conexão perdida")).when(c).rollback();
        Fornecedor fornecedor = new Fornecedor(c, nova);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        assertThrows(IllegalStateException.class, () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO,
                () -> { throw new IllegalStateException("Neo4j indisponível"); }));

        verify(c, never()).setAutoCommit(true); // reativar confirmaria a marcação
        verify(c, never()).commit();
        verify(c).close();
        mapeador.buscar("Account", 1);
        assertEquals(2, fornecedor.chamadas());
    }

    @Test
    void falha_ao_reativar_o_auto_commit_descarta_a_conexao() throws SQLException {
        Connection c = conexaoValida();
        doThrow(new SQLException("conexão perdida")).when(c).setAutoCommit(true);
        Fornecedor fornecedor = new Fornecedor(c, conexaoValida());
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        assertEquals(ResultadoAplicacao.APLICADO, mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }));

        verify(c).close();
        mapeador.buscar("Account", 1);
        assertEquals(2, fornecedor.chamadas());
    }

    @Test
    void falha_ao_desligar_o_auto_commit_descarta_e_nao_escreve() throws SQLException {
        Connection c = conexaoValida();
        doThrow(new SQLException("conexão perdida")).when(c).setAutoCommit(false);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));
        AtomicInteger escritas = new AtomicInteger();

        assertThrows(MapeamentoIdsException.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, escritas::incrementAndGet));

        assertEquals(0, escritas.get());
        verify(c).close();
    }

    @Test
    void operacoes_dentro_da_escrita_usam_a_mesma_conexao_sem_revalidar() throws SQLException {
        Connection c = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(c);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);
        List<UUID> vistos = new ArrayList<>();

        mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> {
            vistos.add(mapeador.resolverOuCriar("Customer", 7));
            vistos.add(mapeador.buscar("Customer", 7).orElseThrow());
        });

        assertEquals(List.of(EXISTENTE, EXISTENTE), vistos);
        assertEquals(1, fornecedor.chamadas());
        verify(c, never()).isValid(anyInt());
    }

    @Test
    void sql_exception_dentro_da_escrita_nao_fecha_a_conexao_no_meio_da_transacao() throws SQLException {
        Connection c = conexaoValida();
        when(c.prepareStatement(MapeadorIdsJdbc.SELECIONAR)).thenThrow(new SQLException("timeout"));
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));

        assertThrows(MapeamentoIdsException.class, () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO,
                () -> mapeador.buscar("Customer", 7)));

        InOrder ordem = inOrder(c);
        ordem.verify(c).rollback();
        ordem.verify(c).setAutoCommit(true);
        verify(c, never()).close();
    }

    @Test
    void aplicar_aninhado_e_recusado_e_a_transacao_externa_e_desfeita() throws SQLException {
        Connection c = conexaoValida();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO,
                        () -> mapeador.aplicarSeMaisRecente("Customer", 7, MOMENTO, () -> { })));

        assertTrue(e.getMessage().contains("dentro de outra escrita"), e.getMessage());
        verify(c).setAutoCommit(false);
        verify(c).rollback();
        verify(c, never()).commit();
    }

    // --- fechamento --------------------------------------------------------------------------------

    @Test
    void close_fecha_a_conexao_e_e_idempotente() throws SQLException {
        Connection c = conexaoValida();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));
        mapeador.buscar("Account", 1);

        mapeador.close();
        mapeador.close();

        verify(c, times(1)).close();
    }

    @Test
    void close_sem_operacoes_nao_pede_conexao() {
        Fornecedor fornecedor = new Fornecedor(mock(Connection.class));
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);

        mapeador.close();

        assertEquals(0, fornecedor.chamadas());
    }

    @Test
    void close_engole_falha_ao_fechar() throws SQLException {
        Connection c = conexaoValida();
        doThrow(new SQLException("já fechada")).when(c).close();
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(new Fornecedor(c));
        mapeador.buscar("Account", 1);

        assertDoesNotThrow(mapeador::close);
    }

    @Test
    void operacao_apos_close_falha_de_forma_clara_sem_reabrir() throws SQLException {
        Connection c = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(c);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);
        mapeador.buscar("Account", 1);
        mapeador.close();

        for (Runnable operacao : List.<Runnable>of(
                () -> mapeador.buscar("Account", 1),
                () -> mapeador.resolverOuCriar("Account", 1),
                () -> mapeador.aplicarSeMaisRecente("Account", 1, MOMENTO, () -> { }),
                mapeador::garantirEsquema)) {
            MapeamentoIdsException e = assertThrows(MapeamentoIdsException.class, operacao::run);
            assertTrue(e.getMessage().contains("fechado"), e.getMessage());
        }
        assertEquals(1, fornecedor.chamadas());
    }

    // --- concorrência --------------------------------------------------------------------------------

    @Test
    void varias_threads_compartilham_uma_unica_conexao_sem_erro() throws Exception {
        Connection c = conexaoValida();
        Fornecedor fornecedor = new Fornecedor(c);
        MapeadorIdsJdbc mapeador = new MapeadorIdsJdbc(fornecedor);
        int threads = 8;
        int operacoesPorThread = 200;
        CountDownLatch largada = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> resultados = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                long base = t * 1_000L;
                Callable<Integer> tarefa = () -> {
                    largada.await();
                    int aplicados = 0;
                    for (int i = 0; i < operacoesPorThread; i++) {
                        mapeador.resolverOuCriar("Account", base + i);
                        mapeador.buscar("Device", base + i);
                        if (mapeador.aplicarSeMaisRecente("Account", base + i, MOMENTO, () -> { })
                                == ResultadoAplicacao.APLICADO) {
                            aplicados++;
                        }
                    }
                    return aplicados;
                };
                resultados.add(executor.submit(tarefa));
            }
            largada.countDown();
            int total = 0;
            for (Future<Integer> r : resultados) {
                total += r.get(30, TimeUnit.SECONDS); // relança qualquer exceção das threads
            }
            assertEquals(threads * operacoesPorThread, total);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, fornecedor.chamadas());
        verify(c, times(threads * operacoesPorThread)).setAutoCommit(false);
        verify(c, times(threads * operacoesPorThread)).setAutoCommit(true);
        verify(c, never()).close();
    }
}
