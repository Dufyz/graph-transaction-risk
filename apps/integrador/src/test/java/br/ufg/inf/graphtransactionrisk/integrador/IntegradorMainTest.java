package br.ufg.inf.graphtransactionrisk.integrador;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.PublicadorDlqRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.RepositorioDeadLetterJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.massa.ConfiguracaoMassa;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocioJdbc;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.time.Duration;
import java.util.List;
import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.neo4j.driver.exceptions.ServiceUnavailableException;

class IntegradorMainTest {

    private final CamelContext camel = new DefaultCamelContext();
    private final EscutaRedis escuta = mock(EscutaRedis.class);
    private final Reprocessador reprocessador = mock(Reprocessador.class);
    private final EscritorNeo4j escritor = mock(EscritorNeo4j.class);
    private final MapeadorIdsJdbc mapeador = mock(MapeadorIdsJdbc.class);
    private final RepositorioEventosProcessadosJdbc processados = mock(RepositorioEventosProcessadosJdbc.class);
    private final RepositorioDeadLetterJdbc deadLetters = mock(RepositorioDeadLetterJdbc.class);
    private final PublicadorDlqRedis publicadorDlq = mock(PublicadorDlqRedis.class);
    private final EscritorNegocioJdbc negocio = mock(EscritorNegocioJdbc.class);
    private final RotaRoteamento rotas = new RotaRoteamento(Tradutores.doDesktop(), mock(MapeadorIds.class), escritor,
            mock(RepositorioEventosProcessados.class), FalhasParaTeste.SEM_ATRASO, new FalhasParaTeste().encaminhador());
    private final IntegradorMain.Componentes componentes = new IntegradorMain.Componentes(escritor, mapeador,
            processados, deadLetters, publicadorDlq, negocio, ConfiguracaoFalhas.PADRAO, rotas);

    @AfterEach
    void fechar() throws Exception {
        camel.close();
    }

    @Test
    void iniciar_sobe_as_rotas_depois_a_escuta_e_por_fim_o_reprocessamento() throws Exception {
        IntegradorMain.iniciar(camel, rotas, escuta, reprocessador, ConfiguracaoFalhas.PADRAO);

        assertTrue(camel.isStarted());
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_ENTRADA).isStarted());
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_PG_PARA_NEO).isStarted());
        InOrder ordem = inOrder(escuta, reprocessador);
        ordem.verify(escuta).start();
        ordem.verify(reprocessador).iniciar(Duration.ofSeconds(30));
    }

    @Test
    void falha_no_start_da_escuta_e_propagada_sem_iniciar_o_reprocessamento() {
        IllegalStateException falha = new IllegalStateException("Redis fora do ar");
        doThrow(falha).when(escuta).start();

        assertSame(falha, assertThrows(IllegalStateException.class,
                () -> IntegradorMain.iniciar(camel, rotas, escuta, reprocessador, ConfiguracaoFalhas.PADRAO)));
        verify(reprocessador, never()).iniciar(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void encerrar_fecha_tudo_na_ordem_mesmo_se_a_escuta_falhar() throws Exception {
        IntegradorMain.iniciar(camel, rotas, escuta, reprocessador, ConfiguracaoFalhas.PADRAO);
        doThrow(new IllegalStateException("falha ao fechar")).when(escuta).close();

        assertDoesNotThrow(() -> IntegradorMain.encerrar(reprocessador, escuta, camel, componentes));

        InOrder ordem = inOrder(reprocessador, escuta, publicadorDlq, escritor, negocio, mapeador, processados,
                deadLetters);
        ordem.verify(reprocessador).close();
        ordem.verify(escuta).close();
        ordem.verify(publicadorDlq).close();
        ordem.verify(escritor).close();
        ordem.verify(negocio).close();
        ordem.verify(mapeador).close();
        ordem.verify(processados).close();
        ordem.verify(deadLetters).close();
        assertTrue(camel.isStopped());
    }

    @Test
    void encerrar_registra_falha_ao_fechar_o_neo4j_sem_propagar() throws Exception {
        camel.start();
        doThrow(new IllegalStateException("driver já fechado")).when(escritor).close();

        assertDoesNotThrow(() -> IntegradorMain.encerrar(null, null, camel, componentes));
        assertTrue(camel.isStopped());
        verify(negocio).close();
        verify(mapeador).close();
        verify(processados).close();
        verify(deadLetters).close();
    }

    @Test
    void encerrar_registra_falha_ao_fechar_o_mapeador_sem_propagar() throws Exception {
        camel.start();
        doThrow(new IllegalStateException("falha ao fechar")).when(mapeador).close();

        assertDoesNotThrow(() -> IntegradorMain.encerrar(null, null, camel, componentes));
        verify(escritor).close();
        verify(processados).close();
        verify(deadLetters).close();
    }

    @Test
    void encerrar_registra_falha_ao_fechar_o_reprocessador_os_processados_e_a_dlq_sem_propagar() throws Exception {
        camel.start();
        doThrow(new IllegalStateException("falha ao fechar")).when(reprocessador).close();
        doThrow(new IllegalStateException("falha ao fechar")).when(processados).close();
        doThrow(new IllegalStateException("falha ao fechar")).when(publicadorDlq).close();

        assertDoesNotThrow(() -> IntegradorMain.encerrar(reprocessador, escuta, camel, componentes));
        assertTrue(camel.isStopped());
        verify(escuta).close();
        verify(escritor).close();
        verify(mapeador).close();
        verify(deadLetters).close();
    }

    @Test
    void encerrar_registra_falha_ao_fechar_o_escritor_de_negocio_sem_propagar() throws Exception {
        camel.start();
        doThrow(new IllegalStateException("falha ao fechar")).when(negocio).close();

        assertDoesNotThrow(() -> IntegradorMain.encerrar(null, null, camel, componentes));
        verify(mapeador).close();
        verify(processados).close();
        verify(deadLetters).close();
    }

    @Test
    void encerrar_sem_reprocessador_escuta_nem_componentes_fecha_so_o_camel() throws Exception {
        camel.start();

        IntegradorMain.encerrar(null, null, camel, null);

        assertTrue(camel.isStopped());
    }

    @Test
    void montar_falha_cedo_quando_o_neo4j_nao_responde() {
        // portas 1 em localhost: conexão recusada, sem depender de serviço externo
        ConfiguracaoMassa semServicos = new ConfiguracaoMassa("jdbc:postgresql://127.0.0.1:1/risco", "risco", "x",
                "bolt://127.0.0.1:1", "neo4j", "x");

        assertThrows(ServiceUnavailableException.class,
                () -> IntegradorMain.montar(semServicos, "redis://127.0.0.1:1", ConfiguracaoFalhas.PADRAO));
    }

    @Test
    void uri_do_redis_usa_o_padrao_quando_a_variavel_nao_existe() {
        assertEquals("redis://localhost:6379", IntegradorMain.uriRedis(null));
        assertEquals("redis://localhost:6379", IntegradorMain.uriRedis("  "));
        assertEquals("redis://redis:6379", IntegradorMain.uriRedis("redis://redis:6379"));
    }

    @Test
    void assina_os_canais_do_desktop_e_da_api() {
        assertEquals(List.of("spd.pg.events", "spd.neo.events"), IntegradorMain.CANAIS);
    }

    @Test
    void nao_assina_o_canal_da_dlq_para_nao_criar_laco() {
        assertFalse(IntegradorMain.CANAIS.contains(Canais.DLQ));
        // e a própria escuta recusa o canal, mesmo que alguém o acrescente à lista
        List<String> comDlq = List.of(Canais.PG_EVENTS, Canais.DLQ);
        assertThrows(IllegalArgumentException.class,
                () -> new EscutaRedis(io.lettuce.core.RedisURI.create(IntegradorMain.URI_PADRAO), camel, comDlq));
    }
}
