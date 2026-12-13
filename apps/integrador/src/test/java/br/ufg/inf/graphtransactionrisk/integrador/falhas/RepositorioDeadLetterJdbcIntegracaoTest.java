package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.ServicosContainers;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * {@link RepositorioDeadLetterJdbc} contra o PostgreSQL do container ({@link ServicosContainers}),
 * com a tabela criada pelo {@code garantirEsquema()} do mapeador. Sem Docker, é ignorado.
 */
@Testcontainers(disabledWithoutDocker = true)
class RepositorioDeadLetterJdbcIntegracaoTest {

    private RepositorioDeadLetterJdbc repo;

    @BeforeEach
    void abrir() {
        ServicosContainers.limpar();
        ConfiguracaoMassa config = ServicosContainers.config();
        repo = RepositorioDeadLetterJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(), config.pgSenha());
    }

    @AfterEach
    void fechar() {
        repo.close();
    }

    private static DeadLetter.Nova nova(UUID eventId, StatusDeadLetter status, String evento) {
        return new DeadLetter.Nova("spd.pg.events", eventId, "customer.created", "Customer", status,
                "IllegalStateException: Neo4j fora do ar", 4, evento);
    }

    private static Object consultar(String sql) throws SQLException {
        try (Connection c = ServicosContainers.conectarPostgres(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getObject(1);
        }
    }

    @Test
    void garantir_esquema_cria_a_tabela_e_pode_rodar_de_novo() throws SQLException {
        try (Connection c = ServicosContainers.conectarPostgres(); Statement st = c.createStatement()) {
            st.execute("DROP TABLE integracao.dead_letter");
        }
        assertNull(consultar("SELECT to_regclass('integracao.dead_letter')"));
        ConfiguracaoMassa config = ServicosContainers.config();

        try (MapeadorIdsJdbc mapeador = MapeadorIdsJdbc.comDriverManager(config.pgUrl(), config.pgUsuario(),
                config.pgSenha())) {
            mapeador.garantirEsquema();
            mapeador.garantirEsquema(); // idempotente
        }

        assertNotNull(consultar("SELECT to_regclass('integracao.dead_letter')"));
        assertNotNull(consultar("SELECT to_regclass('integracao.dead_letter_pendente')"), "índice dos pendentes");
        assertEquals(1L, repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{}")));
    }

    @Test
    void grava_e_le_todos_os_campos_com_o_json_exato() {
        UUID eventId = UUID.randomUUID();
        String json = "{\"eventId\":\"" + eventId + "\",\"data\":{\"name\":\"João ção \\\"aspas\\\"\"}}";

        long id = repo.registrar(nova(eventId, StatusDeadLetter.PENDENTE, json));

        DeadLetter dl = repo.pendentes(10).get(0);
        assertEquals(id, dl.id());
        assertEquals("spd.pg.events", dl.canal());
        assertEquals(eventId, dl.eventId());
        assertEquals("customer.created", dl.eventType());
        assertEquals("Customer", dl.entityType());
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals("IllegalStateException: Neo4j fora do ar", dl.erro());
        assertEquals(4, dl.tentativas());
        assertEquals(0, dl.reprocessos());
        assertNotNull(dl.criadoEm());
        assertEquals(dl.criadoEm(), dl.atualizadoEm());
        assertEquals(json, dl.evento());
    }

    @Test
    void json_malformado_sem_event_id_e_gravado() {
        repo.registrar(new DeadLetter.Nova("spd.pg.events", null, null, null, StatusDeadLetter.PENDENTE, "x", 1,
                "{malformado"));

        DeadLetter dl = repo.pendentes(1).get(0);
        assertNull(dl.eventId());
        assertNull(dl.eventType());
        assertEquals("{malformado", dl.evento());
    }

    @Test
    void pendentes_vem_em_ordem_de_criacao_sem_invalidos_e_respeitando_o_limite() {
        long primeiro = repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{\"n\":1}"));
        repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.INVALIDO, "{\"n\":2}"));
        long terceiro = repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{\"n\":3}"));
        long quarto = repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{\"n\":4}"));

        assertEquals(List.of(primeiro, terceiro, quarto), repo.pendentes(10).stream().map(DeadLetter::id).toList());
        assertEquals(List.of(primeiro, terceiro), repo.pendentes(2).stream().map(DeadLetter::id).toList());
    }

    @Test
    void falha_de_reprocesso_atualiza_a_mesma_linha_e_reprocessado_sai_dos_pendentes() throws Exception {
        long id = repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{}"));
        Thread.sleep(5); // atualizado_em precisa mudar

        repo.registrarFalhaReprocesso(id, StatusDeadLetter.PENDENTE, "ainda fora");
        repo.registrarFalhaReprocesso(id, StatusDeadLetter.PENDENTE, "ainda fora 2");

        DeadLetter dl = repo.pendentes(10).get(0);
        assertEquals(2, dl.reprocessos());
        assertEquals("ainda fora 2", dl.erro());
        assertTrue(dl.atualizadoEm().isAfter(dl.criadoEm()));
        assertEquals(1L, ((Number) consultarSemExcecao("SELECT count(*) FROM integracao.dead_letter")).longValue());

        repo.marcarReprocessado(id);
        assertTrue(repo.pendentes(10).isEmpty());
        assertEquals("REPROCESSADO", consultarSemExcecao("SELECT status FROM integracao.dead_letter WHERE id = " + id));
    }

    @Test
    void abandonado_sai_dos_pendentes_e_id_inexistente_e_erro() {
        long id = repo.registrar(nova(UUID.randomUUID(), StatusDeadLetter.PENDENTE, "{}"));

        repo.registrarFalhaReprocesso(id, StatusDeadLetter.ABANDONADO, "desisti");

        assertTrue(repo.pendentes(10).isEmpty());
        assertThrows(DeadLetterException.class, () -> repo.marcarReprocessado(id + 100));
        assertFalse(repo.pendentes(10).stream().anyMatch(d -> d.id() == id));
    }

    @Test
    void status_fora_da_lista_e_recusado_pelo_banco() {
        SQLException erro = assertThrows(SQLException.class, () -> {
            try (Connection c = ServicosContainers.conectarPostgres(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO integracao.dead_letter (canal, status, erro, tentativas, evento) "
                        + "VALUES ('c', 'OUTRO', 'e', 1, '{}')");
            }
        });
        assertTrue(erro.getMessage().contains("check"), erro.getMessage());
    }

    private static Object consultarSemExcecao(String sql) {
        try {
            return consultar(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
