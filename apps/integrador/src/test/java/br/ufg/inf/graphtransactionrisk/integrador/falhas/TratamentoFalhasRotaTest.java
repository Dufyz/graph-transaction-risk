package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.cliente;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.CapturaLog;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.RotaRoteamento;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Retry e dead-letter na rota, com Camel de verdade, tradutores reais e dublês: mapeador, eventos
 * processados e dead-letter em memória, escritor Neo4j simulado e publicador de {@code spd.dlq}
 * que só guarda os envelopes.
 */
class TratamentoFalhasRotaTest {

    private static final Instant T1 = Instant.parse("2026-11-27T14:00:00Z");

    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final RepositorioEventosProcessadosEmMemoria processados = new RepositorioEventosProcessadosEmMemoria();
    private final EscritorNeo4j escritor = mock(EscritorNeo4j.class);
    private final FalhasParaTeste dlq = new FalhasParaTeste();
    private CamelContext camel;
    private CapturaLog logDlq;

    private void subir(ConfiguracaoFalhas config) throws Exception {
        camel = new DefaultCamelContext();
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, processados, config,
                dlq.encaminhador()));
        camel.start();
        logDlq = new CapturaLog(EncaminhadorDlq.class);
    }

    @AfterEach
    void fechar() throws Exception {
        if (logDlq != null) {
            logDlq.close();
        }
        if (camel != null) {
            camel.close();
        }
    }

    private Exchange enviar(String json) {
        return enviar(json, null);
    }

    private Exchange enviar(String json, Long dlqId) {
        return camel.createFluentProducerTemplate().to(EscutaRedis.DESTINO).withProcessor(troca -> {
            troca.getMessage().setBody(json);
            troca.getMessage().setHeader(EscutaRedis.HEADER_CANAL, Canais.PG_EVENTS);
            if (dlqId != null) {
                troca.getMessage().setHeader(EncaminhadorDlq.HEADER_DLQ_ID, dlqId);
            }
        }).send();
    }

    private static String clienteCriado(UUID eventId) {
        return JsonEventos.paraJson(CrudOperation.doDesktop(eventId, T1, "customer.created", "Customer", 7L, cliente()));
    }

    private DeadLetter unica() {
        List<DeadLetter> todas = dlq.repositorio.todas();
        assertEquals(1, todas.size(), todas.toString());
        return todas.get(0);
    }

    private JsonObject envelopeUnico() {
        assertEquals(1, dlq.publicados.size(), dlq.publicados.toString());
        return JsonParser.parseString(dlq.publicados.get(0)).getAsJsonObject();
    }

    private void rotasNoAr() {
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_ENTRADA).isStarted());
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_PG_PARA_NEO).isStarted());
    }

    @Test
    void falha_transitoria_tenta_n_vezes_e_depois_vai_para_a_dlq_como_pendente() throws Exception {
        subir(FalhasParaTeste.semAtraso(3));
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());
        UUID eventId = UUID.randomUUID();
        String json = clienteCriado(eventId);

        Exchange troca = enviar(json);

        assertNull(troca.getException(), "a falha é tratada");
        verify(escritor, times(4)).escrever(anyList()); // 1 tentativa + 3 retentativas
        DeadLetter dl = unica();
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals(4, dl.tentativas());
        assertEquals(0, dl.reprocessos());
        assertEquals(eventId, dl.eventId());
        assertEquals("customer.created", dl.eventType());
        assertEquals("Customer", dl.entityType());
        assertEquals(Canais.PG_EVENTS, dl.canal());
        assertEquals(json, dl.evento(), "o JSON original exato");
        assertTrue(dl.erro().contains("IllegalStateException") && dl.erro().contains("Neo4j fora do ar"), dl.erro());
        assertTrue(processados.registrados().isEmpty(), "evento com falha não é registrado");

        JsonObject envelope = envelopeUnico();
        assertEquals(dl.id(), envelope.get("dlqId").getAsLong());
        assertEquals(Canais.PG_EVENTS, envelope.get("canal").getAsString());
        assertEquals(eventId.toString(), envelope.get("eventId").getAsString());
        assertEquals("customer.created", envelope.get("eventType").getAsString());
        assertEquals("Customer", envelope.get("entityType").getAsString());
        assertEquals("PENDENTE", envelope.get("status").getAsString());
        assertEquals(dl.erro(), envelope.get("erro").getAsString());
        assertEquals(4, envelope.get("tentativas").getAsInt());
        Instant.parse(envelope.get("falhouEm").getAsString());
        assertEquals(json, envelope.get("evento").getAsString(), "o evento vai como string");
        assertTrue(logDlq.textos(Level.WARNING).stream().anyMatch(t -> t.contains(eventId.toString())
                && t.contains("esgotou as 4 tentativa(s); gravado e publicado na DLQ como PENDENTE")),
                logDlq.registros.toString());
        rotasNoAr();
    }

    @Test
    void sucesso_na_segunda_tentativa_nao_gera_dead_letter() throws Exception {
        subir(FalhasParaTeste.semAtraso(3));
        doThrow(new IllegalStateException("soluço")).doNothing().when(escritor).escrever(anyList());
        UUID eventId = UUID.randomUUID();

        Exchange troca = enviar(clienteCriado(eventId));

        assertEquals("APLICADO", troca.getMessage().getHeader(Reprocessador.HEADER_RESULTADO));
        verify(escritor, times(2)).escrever(anyList());
        assertTrue(dlq.repositorio.todas().isEmpty());
        assertTrue(dlq.publicados.isEmpty());
        assertEquals(java.util.Set.of(eventId), processados.registrados());
    }

    @Test
    void retentativa_depois_de_falha_na_escrita_nao_e_obsoleta_porque_houve_rollback() throws Exception {
        // a 1ª escrita falha dentro de aplicarSeMaisRecente: last_occurred_at não avança, e a
        // retentativa (que reexecuta só o AplicadorEscrita) aplica o evento normalmente
        subir(FalhasParaTeste.semAtraso(1));
        doThrow(new IllegalStateException("soluço")).doNothing().when(escritor).escrever(anyList());

        Exchange troca = enviar(clienteCriado(UUID.randomUUID()));

        assertEquals("APLICADO", troca.getMessage().getHeader(Reprocessador.HEADER_RESULTADO));
    }

    @Test
    void evento_invalido_vai_direto_para_a_dlq_sem_retry() throws Exception {
        subir(FalhasParaTeste.semAtraso(3));
        UUID eventId = UUID.randomUUID();
        String json = JsonEventos.paraJson(
                CrudOperation.doDesktop(eventId, T1, "customer.created", "Customer", 7L, Map.of("name", "Ana")));

        enviar(json);

        verify(escritor, never()).escrever(anyList());
        DeadLetter dl = unica();
        assertEquals(StatusDeadLetter.INVALIDO, dl.status());
        assertEquals(1, dl.tentativas());
        assertEquals(eventId, dl.eventId());
        assertTrue(dl.erro().startsWith("EventoInvalidoException: "), dl.erro());
        assertFalse(dl.erro().contains("Início do JSON"), "o erro não repete o JSON: " + dl.erro());
        assertEquals("INVALIDO", envelopeUnico().get("status").getAsString());
        assertTrue(logDlq.textos(Level.WARNING).get(0)
                .contains("é inválido (sem retry); gravado e publicado na DLQ como INVALIDO"), logDlq.registros.toString());
    }

    @Test
    void falha_de_registro_no_postgres_tambem_tem_retry() throws Exception {
        subir(FalhasParaTeste.semAtraso(2));
        RepositorioEventosProcessadosEmMemoria quebrado = new RepositorioEventosProcessadosEmMemoria() {
            private int chamadas;

            @Override
            public synchronized boolean registrar(UUID eventId) {
                if (++chamadas == 1) {
                    throw new IllegalStateException("PostgreSQL piscou");
                }
                return super.registrar(eventId);
            }
        };
        camel.close();
        camel = new DefaultCamelContext();
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, quebrado,
                FalhasParaTeste.semAtraso(2), dlq.encaminhador()));
        camel.start();
        UUID eventId = UUID.randomUUID();

        Exchange troca = enviar(clienteCriado(eventId));

        // a retentativa reexecuta só o registrador: a escrita no Neo4j não se repete
        assertEquals("APLICADO", troca.getMessage().getHeader(Reprocessador.HEADER_RESULTADO));
        verify(escritor, times(1)).escrever(anyList());
        assertEquals(java.util.Set.of(eventId), quebrado.registrados());
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void json_malformado_sem_event_id_e_gravado_mesmo_assim() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);

        enviar("{malformado");

        DeadLetter dl = unica();
        assertEquals(StatusDeadLetter.INVALIDO, dl.status());
        assertNull(dl.eventId());
        assertNull(dl.eventType());
        assertNull(dl.entityType());
        assertEquals("{malformado", dl.evento());
        JsonObject envelope = envelopeUnico();
        assertTrue(envelope.get("eventId").isJsonNull());
        assertEquals("{malformado", envelope.get("evento").getAsString());
        assertTrue(logDlq.textos(Level.WARNING).get(0).contains("Evento desconhecido"), logDlq.registros.toString());
    }

    @Test
    void envelope_recusado_pelo_validador_ainda_tem_a_identificacao_lida_do_json() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);
        UUID eventId = UUID.randomUUID();
        String versao2 = clienteCriado(eventId).replace("\"schemaVersion\":1", "\"schemaVersion\":2");

        enviar(versao2);

        DeadLetter dl = unica();
        assertEquals(eventId, dl.eventId());
        assertEquals("customer.created", dl.eventType());
        assertEquals("Customer", dl.entityType());
        assertTrue(dl.erro().contains("schemaVersion 2"), dl.erro());
    }

    @Test
    void event_id_que_nao_e_uuid_fica_nulo_e_json_que_nao_e_objeto_tambem_e_gravado() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);

        enviar("{\"eventId\":\"abc\",\"eventType\":{\"x\":1}}");
        enviar("[1,2,3]");

        List<DeadLetter> todas = dlq.repositorio.todas();
        assertEquals(2, todas.size());
        assertNull(todas.get(0).eventId());
        assertNull(todas.get(0).eventType(), "campo que não é texto fica nulo");
        assertEquals("[1,2,3]", todas.get(1).evento());
    }

    @Test
    void falha_ao_gravar_a_dead_letter_nao_derruba_a_rota_e_ainda_publica() throws Exception {
        subir(FalhasParaTeste.semAtraso(1));
        dlq.repositorio.falharCom(new DeadLetterException("PostgreSQL fora do ar"));
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());
        UUID eventId = UUID.randomUUID();

        Exchange troca = enviar(clienteCriado(eventId));

        assertNull(troca.getException());
        JsonObject envelope = envelopeUnico();
        assertTrue(envelope.get("dlqId").isJsonNull(), "sem linha gravada, sem id");
        String erro = logDlq.textos(Level.SEVERE).get(0);
        assertTrue(erro.contains(eventId.toString()) && erro.contains("PostgreSQL fora do ar")
                && erro.contains("{\"eventId\""), erro);
        assertTrue(logDlq.textos(Level.WARNING).get(0).contains("publicado em spd.dlq, mas a gravação na DLQ falhou"),
                logDlq.registros.toString());
        rotasNoAr();

        // a rota segue funcionando
        doNothing().when(escritor).escrever(anyList());
        assertEquals("APLICADO", enviar(clienteCriado(UUID.randomUUID()))
                .getMessage().getHeader(Reprocessador.HEADER_RESULTADO));
    }

    @Test
    void falha_ao_publicar_nao_derruba_a_rota_e_a_linha_fica_gravada() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);
        dlq.falharPublicacaoCom(new IllegalStateException("Redis fora do ar"));
        String longo = "{" + "y".repeat(1000);

        Exchange troca = enviar(longo);

        assertNull(troca.getException());
        assertEquals(StatusDeadLetter.INVALIDO, unica().status());
        String erro = logDlq.textos(Level.SEVERE).get(0);
        assertTrue(erro.contains("Redis fora do ar") && erro.contains("eventId=desconhecido"), erro);
        assertTrue(erro.contains("y".repeat(EncaminhadorDlq.LIMITE_LOG - 1) + "..."), "início do JSON truncado");
        assertTrue(logDlq.textos(Level.WARNING).get(0).contains("gravado na DLQ, mas a publicação em spd.dlq falhou"),
                logDlq.registros.toString());
        rotasNoAr();
    }

    @Test
    void falha_ao_gravar_e_ao_publicar_ao_mesmo_tempo_tambem_nao_derruba_a_rota() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);
        dlq.repositorio.falharCom(new DeadLetterException("PostgreSQL fora do ar"));
        dlq.falharPublicacaoCom(new IllegalStateException("Redis fora do ar"));

        assertNull(enviar("{malformado").getException());
        assertEquals(2, logDlq.textos(Level.SEVERE).size(), logDlq.registros.toString());
        assertTrue(logDlq.textos(Level.WARNING).get(0).contains("nem gravado nem publicado na DLQ"),
                logDlq.registros.toString());
        rotasNoAr();
    }

    @Test
    void retry_desligado_tenta_uma_vez_so() throws Exception {
        subir(FalhasParaTeste.semAtraso(0));
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());

        enviar(clienteCriado(UUID.randomUUID()));

        verify(escritor, times(1)).escrever(anyList());
        assertEquals(1, unica().tentativas());
    }

    @Test
    void backoff_espera_entre_as_tentativas() throws Exception {
        // 2 retentativas: 40 ms e depois min(80, 60) = 60 ms
        subir(new ConfiguracaoFalhas(2, 40, 2.0, 60, 30, 10));
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());

        long inicio = System.nanoTime();
        enviar(clienteCriado(UUID.randomUUID()));
        long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

        verify(escritor, times(3)).escrever(anyList());
        assertTrue(decorridoMs >= 100, "esperou só " + decorridoMs + " ms");
        assertEquals(3, unica().tentativas());
    }

    @Test
    void reenvio_do_reprocessador_nao_tem_retry_nem_cria_outra_linha() throws Exception {
        subir(FalhasParaTeste.semAtraso(3));
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());
        try (CapturaLog logRota = new CapturaLog(RotaRoteamento.class)) {
            Exchange troca = enviar(clienteCriado(UUID.randomUUID()), 42L);

            assertNull(troca.getException());
            assertTrue(troca.getProperty(Exchange.EXCEPTION_CAUGHT) instanceof IllegalStateException);
            verify(escritor, times(1)).escrever(anyList());
            assertTrue(dlq.repositorio.todas().isEmpty());
            assertTrue(dlq.publicados.isEmpty());
            // nada foi para a DLQ: nenhum aviso diz que foi (quem registra é o Reprocessador)
            assertTrue(logRota.textos(Level.WARNING).isEmpty(), logRota.registros.toString());
            assertTrue(logDlq.textos(Level.WARNING).isEmpty(), logDlq.registros.toString());
            assertTrue(logDlq.textos(Level.FINE).stream().anyMatch(t -> t.contains("dead letter 42")),
                    logDlq.registros.toString());
        }
    }

    @Test
    void canal_ausente_e_gravado_como_desconhecido() throws Exception {
        subir(FalhasParaTeste.SEM_ATRASO);

        camel.createProducerTemplate().sendBody(EscutaRedis.DESTINO, "{malformado");

        assertEquals(EncaminhadorDlq.CANAL_DESCONHECIDO, unica().canal());
    }
}
