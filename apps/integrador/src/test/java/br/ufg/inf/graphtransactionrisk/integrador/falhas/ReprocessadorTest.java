package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.cliente;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.CapturaLog;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.Processor;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link Reprocessador} com Camel de verdade (a mesma {@link RotaRoteamento} da produção), dead-letter
 * e eventos processados em memória e escritor Neo4j simulado.
 */
class ReprocessadorTest {

    private static final Instant T1 = Instant.parse("2026-11-27T14:00:00Z");
    private static final int LIMITE = 3;

    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final RepositorioEventosProcessadosEmMemoria processados = new RepositorioEventosProcessadosEmMemoria();
    private final EscritorNeo4j escritor = mock(EscritorNeo4j.class);
    private final FalhasParaTeste dlq = new FalhasParaTeste();
    private final RepositorioDeadLetterEmMemoria repo = dlq.repositorio;
    private final CamelContext camel = new DefaultCamelContext();
    private Reprocessador reprocessador;

    @BeforeEach
    void subir() throws Exception {
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, processados,
                FalhasParaTeste.semAtraso(3), dlq.encaminhador()));
        camel.start();
        reprocessador = new Reprocessador(repo, camel, LIMITE);
    }

    @AfterEach
    void fechar() throws Exception {
        reprocessador.close();
        camel.close();
    }

    private static String clienteCriado(UUID eventId, long pgId) {
        return JsonEventos.paraJson(CrudOperation.doDesktop(eventId, T1, "customer.created", "Customer", pgId, cliente()));
    }

    /** Grava uma dead letter como a rota gravaria depois de esgotar o retry. */
    private long pendente(String json) {
        return repo.registrar(new DeadLetter.Nova(Canais.PG_EVENTS, null, "customer.created", "Customer",
                StatusDeadLetter.PENDENTE, "IllegalStateException: Neo4j fora do ar", 4, json));
    }

    @Test
    void sucesso_marca_reprocessado_e_registra_o_evento() {
        UUID eventId = UUID.randomUUID();
        long id = pendente(clienteCriado(eventId, 7L));

        Reprocessador.Resumo resumo = reprocessador.reprocessarPendentes();

        assertEquals(new Reprocessador.Resumo(true, 1, 0), resumo);
        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(id).status());
        verify(escritor, times(1)).escrever(anyList());
        assertEquals(Set.of(eventId), processados.registrados());
        assertTrue(dlq.publicados.isEmpty(), "reprocesso não publica de novo em spd.dlq");
    }

    @Test
    void falha_mantem_pendente_incrementa_reprocessos_na_mesma_linha_e_nao_faz_retry() {
        doThrow(new IllegalStateException("ainda fora")).when(escritor).escrever(anyList());
        long id = pendente(clienteCriado(UUID.randomUUID(), 7L));

        Reprocessador.Resumo resumo;
        try (CapturaLog log = new CapturaLog(Reprocessador.class);
             CapturaLog logRota = new CapturaLog(RotaRoteamento.class);
             CapturaLog logDlq = new CapturaLog(EncaminhadorDlq.class)) {
            resumo = reprocessador.reprocessarPendentes();

            assertTrue(log.textos(Level.INFO).stream().anyMatch(t -> t.contains("Reprocesso da dead letter " + id)
                    && t.contains("falhou; continua PENDENTE (reprocessos=1)")), log.registros.toString());
            // a mensagem de entrada na DLQ não aparece no reprocesso
            assertTrue(logRota.textos(Level.WARNING).isEmpty(), logRota.registros.toString());
            assertTrue(logDlq.textos(Level.WARNING).isEmpty(), logDlq.registros.toString());
        }

        assertEquals(new Reprocessador.Resumo(true, 0, 1), resumo);
        assertEquals(1, repo.todas().size(), "não cria uma segunda linha");
        DeadLetter dl = repo.linha(id);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals(1, dl.reprocessos());
        assertEquals(4, dl.tentativas(), "as tentativas da entrega original não mudam");
        assertTrue(dl.erro().contains("ainda fora"), dl.erro());
        verify(escritor, times(1)).escrever(anyList());
        assertTrue(dlq.publicados.isEmpty());
    }

    @Test
    void vira_abandonado_ao_atingir_o_limite_e_deixa_de_ser_lida() {
        doThrow(new IllegalStateException("ainda fora")).when(escritor).escrever(anyList());
        long id = pendente(clienteCriado(UUID.randomUUID(), 7L));

        try (CapturaLog log = new CapturaLog(Reprocessador.class)) {
            for (int i = 0; i < LIMITE; i++) {
                reprocessador.reprocessarPendentes();
            }
            assertTrue(log.textos(Level.WARNING).stream().anyMatch(t -> t.contains("passa a ABANDONADO (reprocessos=" + LIMITE + ")")), log.registros.toString());
        }

        assertEquals(StatusDeadLetter.ABANDONADO, repo.linha(id).status());
        assertEquals(LIMITE, repo.linha(id).reprocessos());
        assertEquals(new Reprocessador.Resumo(true, 0, 0), reprocessador.reprocessarPendentes());
        verify(escritor, times(LIMITE)).escrever(anyList());
    }

    @Test
    void invalido_nunca_e_reprocessado() {
        long id = repo.registrar(new DeadLetter.Nova(Canais.PG_EVENTS, null, null, null, StatusDeadLetter.INVALIDO,
                "EventoInvalidoException: JSON malformado", 1, "{malformado"));

        assertEquals(new Reprocessador.Resumo(true, 0, 0), reprocessador.reprocessarPendentes());
        assertEquals(StatusDeadLetter.INVALIDO, repo.linha(id).status());
        assertEquals(0, repo.linha(id).reprocessos());
    }

    @Test
    void pendente_que_agora_e_invalido_vira_invalido_e_o_ciclo_continua() {
        long invalido = pendente("{malformado");
        long valido = pendente(clienteCriado(UUID.randomUUID(), 7L));

        Reprocessador.Resumo resumo = reprocessador.reprocessarPendentes();

        assertEquals(new Reprocessador.Resumo(true, 1, 1), resumo);
        assertEquals(StatusDeadLetter.INVALIDO, repo.linha(invalido).status());
        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(valido).status());
        assertEquals(2, repo.todas().size(), "nenhuma linha nova");
    }

    @Test
    void duplicata_conta_como_sucesso() {
        UUID eventId = UUID.randomUUID();
        processados.registrar(eventId); // a escrita deu certo antes; só o registro tinha falhado
        long id = pendente(clienteCriado(eventId, 7L));

        assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());

        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(id).status());
        verify(escritor, never()).escrever(anyList());
    }

    @Test
    void evento_obsoleto_conta_como_sucesso_e_nao_sobrescreve_o_mais_novo() {
        // um updated mais novo já foi aplicado; a dead letter é um created mais antigo
        String novo = JsonEventos.paraJson(CrudOperation.doDesktop(UUID.randomUUID(), T1.plusSeconds(60),
                "customer.updated", "Customer", 7L, cliente()));
        camel.createProducerTemplate().sendBodyAndHeader(
                br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis.DESTINO, novo,
                br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis.HEADER_CANAL, Canais.PG_EVENTS);
        long id = pendente(clienteCriado(UUID.randomUUID(), 7L));

        assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());

        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(id).status());
        verify(escritor, times(1)).escrever(anyList()); // só o updated
    }

    @Test
    void reprocessa_em_ordem_de_criacao_e_para_na_primeira_falha_transitoria() {
        doNothing().doThrow(new IllegalStateException("caiu de novo")).when(escritor).escrever(anyList());
        long primeiro = pendente(clienteCriado(UUID.randomUUID(), 7L));
        long segundo = pendente(clienteCriado(UUID.randomUUID(), 8L));
        long terceiro = pendente(clienteCriado(UUID.randomUUID(), 9L));

        Reprocessador.Resumo resumo = reprocessador.reprocessarPendentes();

        assertEquals(new Reprocessador.Resumo(true, 1, 1), resumo);
        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(primeiro).status());
        assertEquals(StatusDeadLetter.PENDENTE, repo.linha(segundo).status());
        assertEquals(1, repo.linha(segundo).reprocessos());
        assertEquals(0, repo.linha(terceiro).reprocessos(), "fica para o próximo ciclo");
        verify(escritor, times(2)).escrever(anyList());
    }

    @Test
    void canal_sem_tratamento_termina_sem_resultado_e_conta_como_falha() {
        String daApi = JsonEventos.paraJson(CrudOperation.daApi("card.created", "Card",
                UUID.randomUUID().toString(), UUID.randomUUID(), Map.of("number", "4111")));
        // canal que a rota não trata (em spd.neo.events, Card daria INVALIDO por não ter tradutor)
        long id = repo.registrar(new DeadLetter.Nova("spd.outro.canal", null, null, null, StatusDeadLetter.PENDENTE,
                "x", 4, daApi));

        reprocessador.reprocessarPendentes();

        assertEquals(StatusDeadLetter.PENDENTE, repo.linha(id).status());
        assertTrue(repo.linha(id).erro().contains("sem resultado"), repo.linha(id).erro());
    }

    @Test
    void falha_ao_listar_e_registrada_sem_lancar() {
        repo.falharCom(new DeadLetterException("PostgreSQL fora do ar"));

        try (CapturaLog log = new CapturaLog(Reprocessador.class)) {
            assertEquals(new Reprocessador.Resumo(true, 0, 0), reprocessador.reprocessarPendentes());
            assertTrue(log.textos(Level.WARNING).get(0).contains("PostgreSQL fora do ar"), log.registros.toString());
        }
    }

    @Test
    void falha_ao_atualizar_a_linha_e_registrada_e_interrompe_o_ciclo() {
        RepositorioDeadLetter quebrado = mock(RepositorioDeadLetter.class);
        DeadLetter dl = new DeadLetter(5, Canais.PG_EVENTS, null, null, null, StatusDeadLetter.PENDENTE, "x", 4, 0,
                T1, T1, clienteCriado(UUID.randomUUID(), 7L));
        DeadLetter outra = new DeadLetter(6, Canais.PG_EVENTS, null, null, null, StatusDeadLetter.PENDENTE, "x", 4, 0,
                T1, T1, clienteCriado(UUID.randomUUID(), 8L));
        when(quebrado.pendentes(Reprocessador.LOTE)).thenReturn(List.of(dl, outra));
        doThrow(new DeadLetterException("PostgreSQL fora do ar")).when(quebrado).marcarReprocessado(5);

        try (Reprocessador r = new Reprocessador(quebrado, camel, LIMITE);
             CapturaLog log = new CapturaLog(Reprocessador.class)) {
            assertEquals(new Reprocessador.Resumo(true, 0, 0), r.reprocessarPendentes());
            assertTrue(log.textos(Level.SEVERE).get(0).contains("dead letter 5"), log.registros.toString());
        }
        verify(quebrado, never()).marcarReprocessado(6);
    }

    @Test
    void troca_com_excecao_nao_tratada_conta_como_falha() {
        ProducerTemplate produtor = mock(ProducerTemplate.class);
        Exchange troca = new DefaultExchange(camel);
        troca.setException(new IllegalStateException("rota parada"));
        when(produtor.request(anyString(), any(Processor.class))).thenReturn(troca);
        long id = pendente(clienteCriado(UUID.randomUUID(), 7L));

        try (Reprocessador r = new Reprocessador(repo, produtor, LIMITE)) {
            assertEquals(1, r.reprocessarPendentes().falhas());
        }
        assertTrue(repo.linha(id).erro().contains("rota parada"), repo.linha(id).erro());
        verify(produtor).stop();
    }

    @Test
    void ciclo_nao_roda_junto_com_outro() throws Exception {
        ProducerTemplate produtor = mock(ProducerTemplate.class);
        CountDownLatch dentro = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        when(produtor.request(anyString(), any(Processor.class))).thenAnswer(inv -> {
            dentro.countDown();
            assertTrue(liberar.await(5, TimeUnit.SECONDS));
            Exchange troca = new DefaultExchange(camel);
            troca.getMessage().setHeader(Reprocessador.HEADER_RESULTADO, "APLICADO");
            return troca;
        });
        pendente(clienteCriado(UUID.randomUUID(), 7L));

        try (Reprocessador r = new Reprocessador(repo, produtor, LIMITE)) {
            Thread primeiro = new Thread(r::reprocessarPendentes);
            primeiro.start();
            assertTrue(dentro.await(5, TimeUnit.SECONDS));

            assertFalse(r.reprocessarPendentes().executado(), "o segundo ciclo é ignorado");

            liberar.countDown();
            primeiro.join(5_000);
        }
        verify(produtor, times(1)).request(anyString(), any(Processor.class));
    }

    @Test
    void iniciar_roda_um_ciclo_logo_e_close_para_o_agendamento() throws Exception {
        long id = pendente(clienteCriado(UUID.randomUUID(), 7L));

        reprocessador.iniciar(Duration.ofHours(1));

        long limite = System.currentTimeMillis() + 5_000;
        while (repo.linha(id).status() != StatusDeadLetter.REPROCESSADO && System.currentTimeMillis() < limite) {
            Thread.sleep(20);
        }
        assertEquals(StatusDeadLetter.REPROCESSADO, repo.linha(id).status());
        assertThrows(IllegalStateException.class, () -> reprocessador.iniciar(Duration.ofSeconds(1)));

        reprocessador.close();
        reprocessador.close(); // idempotente
        assertThrows(IllegalStateException.class, () -> reprocessador.iniciar(Duration.ofSeconds(1)));
    }

    @Test
    void excecao_inesperada_no_ciclo_agendado_nao_cancela_o_agendamento() throws Exception {
        RepositorioDeadLetter comRuntime = mock(RepositorioDeadLetter.class);
        CountDownLatch ciclos = new CountDownLatch(2);
        DeadLetter dl = new DeadLetter(1, Canais.PG_EVENTS, null, null, null, StatusDeadLetter.PENDENTE, "x", 4, 0,
                T1, T1, "{}");
        when(comRuntime.pendentes(Reprocessador.LOTE)).thenAnswer(inv -> {
            ciclos.countDown();
            return List.of(dl);
        });
        ProducerTemplate produtor = mock(ProducerTemplate.class);
        when(produtor.request(anyString(), any(Processor.class))).thenThrow(new IllegalStateException("Camel parado"));

        try (Reprocessador r = new Reprocessador(comRuntime, produtor, LIMITE)) {
            r.iniciar(Duration.ofMillis(10));
            assertTrue(ciclos.await(5, TimeUnit.SECONDS), "o agendamento continuou depois da exceção");
        }
    }

    @Test
    void argumentos_invalidos_sao_recusados() {
        assertThrows(IllegalArgumentException.class, () -> new Reprocessador(repo, camel, 0));
        assertThrows(NullPointerException.class, () -> new Reprocessador(null, camel, 1));
        assertThrows(NullPointerException.class, () -> new Reprocessador(repo, (CamelContext) null, 1));
        assertThrows(IllegalArgumentException.class, () -> reprocessador.iniciar(Duration.ZERO));
        assertThrows(NullPointerException.class, () -> reprocessador.iniciar(null));
    }
}
