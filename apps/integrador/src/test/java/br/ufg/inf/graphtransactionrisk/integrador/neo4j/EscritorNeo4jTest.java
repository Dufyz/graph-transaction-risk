package br.ufg.inf.graphtransactionrisk.integrador.neo4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionCallback;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

class EscritorNeo4jTest {

    private final Driver driver = mock(Driver.class);
    private final Session sessao = mock(Session.class);
    private final TransactionContext tx = mock(TransactionContext.class);
    private final Result resultado = mock(Result.class);
    private EscritorNeo4j escritor;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void preparar() {
        when(driver.session()).thenReturn(sessao);
        when(sessao.executeWrite(any(TransactionCallback.class)))
                .thenAnswer(chamada -> ((TransactionCallback<Object>) chamada.getArgument(0)).execute(tx));
        when(tx.run(anyString(), anyMap())).thenReturn(resultado);
        when(sessao.run(anyString())).thenReturn(resultado);
        escritor = new EscritorNeo4j(driver);
    }

    @Test
    @SuppressWarnings("unchecked")
    void executa_todos_os_comandos_na_ordem_em_uma_unica_transacao() {
        ComandoNeo4j a = new ComandoNeo4j("MERGE (c:Customer {id: $id})", Map.of("id", "1"));
        ComandoNeo4j b = new ComandoNeo4j("MERGE (a:Account {id: $id})", Map.of("id", "2"));

        escritor.escrever(List.of(a, b));

        verify(sessao, times(1)).executeWrite(any(TransactionCallback.class));
        InOrder ordem = inOrder(tx, resultado, sessao);
        ordem.verify(tx).run(a.cypher(), a.params());
        ordem.verify(resultado).consume();
        ordem.verify(tx).run(b.cypher(), b.params());
        ordem.verify(resultado).consume();
        ordem.verify(sessao).close();
    }

    @Test
    void lista_vazia_nao_abre_sessao() {
        escritor.escrever(List.of());
        verify(driver, never()).session();
    }

    @Test
    void falha_de_um_comando_e_propagada_e_a_sessao_e_fechada() {
        ServiceUnavailableException falha = new ServiceUnavailableException("Neo4j fora do ar");
        when(tx.run(anyString(), anyMap())).thenThrow(falha);

        ServiceUnavailableException e = assertThrows(ServiceUnavailableException.class,
                () -> escritor.escrever(List.of(new ComandoNeo4j("RETURN 1", Map.of()))));

        assertSame(falha, e);
        verify(sessao).close();
    }

    @Test
    void preparar_confere_a_conexao_e_cria_as_restricoes() {
        escritor.preparar();

        InOrder ordem = inOrder(driver, sessao);
        ordem.verify(driver).verifyConnectivity();
        for (String restricao : EscritorNeo4j.RESTRICOES) {
            ordem.verify(sessao).run(restricao);
        }
        ordem.verify(sessao).close();
        assertTrue(EscritorNeo4j.RESTRICOES.stream().anyMatch(r -> r.contains("Customer") && r.contains("UNIQUE")));
    }

    @Test
    void preparar_sem_neo4j_propaga_a_falha_sem_abrir_sessao() {
        doThrow(new ServiceUnavailableException("sem conexão")).when(driver).verifyConnectivity();

        assertThrows(ServiceUnavailableException.class, escritor::preparar);
        verify(driver, never()).session();
    }

    @Test
    void close_fecha_o_driver() {
        escritor.close();
        verify(driver).close();
    }

    @Test
    void construtor_publico_cria_o_driver_sem_conectar() {
        // o driver só conecta no primeiro uso: criar e fechar não exige Neo4j no ar
        try (EscritorNeo4j real = new EscritorNeo4j("bolt://127.0.0.1:1", "neo4j", "senha")) {
            assertThrows(ServiceUnavailableException.class, real::preparar);
        }
        assertThrows(NullPointerException.class, () -> new EscritorNeo4j(null));
        assertThrows(NullPointerException.class, () -> escritor.escrever(null));
    }

    @Test
    void configuracao_do_integrador_usa_tempos_curtos_e_o_construtor_com_config_falha_rapido() {
        org.neo4j.driver.Config config = EscritorNeo4j.configuracaoIntegrador(
                java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(1));
        assertEquals(2_000, config.connectionTimeoutMillis());
        assertEquals(4_000, config.connectionAcquisitionTimeoutMillis());

        long inicio = System.nanoTime();
        try (EscritorNeo4j real = new EscritorNeo4j("bolt://127.0.0.1:1", "neo4j", "senha", config)) {
            assertThrows(ServiceUnavailableException.class,
                    () -> real.escrever(List.of(new ComandoNeo4j("RETURN 1", Map.of()))));
        }
        assertTrue(System.nanoTime() - inicio < java.util.concurrent.TimeUnit.SECONDS.toNanos(10),
                "sem o limite, o driver insistiria por até 30 s");
        assertThrows(NullPointerException.class, () -> new EscritorNeo4j("bolt://127.0.0.1:1", "neo4j", "senha", null));
    }

    @Test
    void comando_copia_os_parametros_aceita_nulos_e_e_imutavel() {
        Map<String, Object> params = new HashMap<>();
        params.put("os", null);
        ComandoNeo4j c = new ComandoNeo4j("RETURN $os", params);
        params.put("extra", 1);

        assertEquals(1, c.params().size());
        assertNull(c.params().get("os"));
        assertThrows(UnsupportedOperationException.class, () -> c.params().put("x", 1));
        assertEquals(Map.of(), new ComandoNeo4j("RETURN 1", null).params());
        assertThrows(NullPointerException.class, () -> new ComandoNeo4j(null, Map.of()));
    }

    @Test
    void gravar_pg_id_faz_match_pelo_id_e_set_do_pg_id() {
        UUID id = UUID.fromString("6f1d2e3c-4b5a-4968-8776-a5b4c3d2e1f0");

        escritor.gravarPgId("Customer", id, 15L);

        verify(tx).run("MATCH (n:Customer {id: $id}) SET n.pgId = $pgId", Map.of("id", id.toString(), "pgId", 15L));
        for (String rotulo : List.of("Account", "Device", "Transaction")) {
            assertTrue(EscritorNeo4j.comandoPgId(rotulo, id, 1L).cypher().startsWith("MATCH (n:" + rotulo + " {id: $id})"));
        }
    }

    @Test
    void gravar_pg_id_recusa_rotulo_sem_pg_id_e_id_nulo() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> escritor.gravarPgId("AccountDevice", id, 1L));
        assertThrows(IllegalArgumentException.class, () -> escritor.gravarPgId("Customer) DETACH DELETE (n", id, 1L));
        assertThrows(NullPointerException.class, () -> escritor.gravarPgId("Customer", null, 1L));
        verify(driver, never()).session();
    }
}
