package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.EventosProcessadosException;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessados;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Receptor idempotente com Camel de verdade: tradutores reais, mapeador e repositório
 * de eventos processados em memória, escritor Neo4j simulado.
 */
class ReceptorIdempotenteTest {

    private static final String PG = Canais.PG_EVENTS;
    private static final Instant T1 = Instant.parse("2026-11-27T14:00:00Z");

    private final CamelContext camel = new DefaultCamelContext();
    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final RepositorioEventosProcessadosEmMemoria processados = new RepositorioEventosProcessadosEmMemoria();
    private final EscritorNeo4j escritor = mock(EscritorNeo4j.class);
    private ProducerTemplate produtor;
    private CapturaLog logVerificador;
    private CapturaLog logRota;

    @BeforeEach
    void subir() throws Exception {
        subirCom(processados);
    }

    private void subirCom(RepositorioEventosProcessados repo) throws Exception {
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, repo,
                FalhasParaTeste.SEM_ATRASO, new FalhasParaTeste().encaminhador()));
        camel.start();
        produtor = camel.createProducerTemplate();
        logVerificador = new CapturaLog(VerificadorDuplicata.class);
        logRota = new CapturaLog(RotaRoteamento.class);
    }

    @AfterEach
    void fechar() throws Exception {
        logVerificador.close();
        logRota.close();
        camel.close();
    }

    private Exchange enviar(String canal, String json) {
        return produtor.request(EscutaRedis.DESTINO, troca -> {
            troca.getMessage().setBody(json);
            troca.getMessage().setHeader(EscutaRedis.HEADER_CANAL, canal);
        });
    }

    private static String json(UUID eventId, String tipo, String entidade, Long pgId, Map<String, Object> dados,
                               Instant quando) {
        return JsonEventos.paraJson(CrudOperation.doDesktop(eventId, quando, tipo, entidade, pgId, dados));
    }

    private static String clienteCriado(UUID eventId) {
        return json(eventId, "customer.created", "Customer", 7L, cliente(), T1);
    }

    private static Object resultado(Exchange troca) {
        return troca.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO);
    }

    @Test
    void o_mesmo_evento_entregue_duas_vezes_grava_no_neo4j_uma_so_vez() {
        UUID eventId = UUID.randomUUID();

        Exchange primeira = enviar(PG, clienteCriado(eventId));
        Exchange segunda = enviar(PG, clienteCriado(eventId));

        assertEquals("APLICADO", resultado(primeira));
        assertEquals(VerificadorDuplicata.DUPLICADO, resultado(segunda));
        assertNull(segunda.getException());
        verify(escritor, times(1)).escrever(anyList());
        assertEquals(Set.of(eventId), processados.registrados());
        assertTrue(logVerificador.textos(Level.INFO).stream()
                        .anyMatch(t -> t.contains(eventId.toString()) && t.contains("duplicado")),
                logVerificador.registros.toString());
        assertTrue(logRota.textos(Level.WARNING).isEmpty(), "duplicata não aciona a onException");
    }

    @Test
    void duplicata_de_transacao_e_de_account_device_tambem_e_descartada() {
        UUID transacaoId = UUID.randomUUID();
        UUID usoId = UUID.randomUUID();
        String tx = json(transacaoId, "transaction.created", "Transaction", 1001L, transacao(), T1);
        String linked = json(usoId, "account_device.linked", "AccountDevice", null, uso(), T1);

        enviar(PG, tx);
        enviar(PG, linked);
        assertEquals(VerificadorDuplicata.DUPLICADO, resultado(enviar(PG, tx)));
        // AccountDevice não tem controle de ordem (last_occurred_at): só o receptor impede a regravação
        assertEquals(VerificadorDuplicata.DUPLICADO, resultado(enviar(PG, linked)));

        verify(escritor, times(2)).escrever(anyList());
        assertEquals(Set.of(transacaoId, usoId), processados.registrados());
    }

    @Test
    void evento_que_falha_na_escrita_nao_e_registrado_e_e_processado_quando_reenviado() {
        UUID eventId = UUID.randomUUID();
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());

        Exchange falhou = enviar(PG, clienteCriado(eventId));

        assertNull(falhou.getException(), "a onException trata e envia para a DLQ");
        assertNull(resultado(falhou));
        assertTrue(processados.registrados().isEmpty(), "a exceção interrompe a rota antes do registrador");
        assertTrue(logRota.textos(Level.WARNING).get(0).contains("Neo4j fora do ar"));

        reset(escritor);
        Exchange reenviado = enviar(PG, clienteCriado(eventId));

        assertEquals("APLICADO", resultado(reenviado));
        verify(escritor, times(1)).escrever(anyList());
        assertEquals(Set.of(eventId), processados.registrados());
    }

    @Test
    void evento_obsoleto_conta_como_tratado_e_e_registrado() {
        enviar(PG, json(UUID.randomUUID(), "customer.updated", "Customer", 7L, cliente(), T1.plusSeconds(60)));
        UUID atrasado = UUID.randomUUID();

        Exchange troca = enviar(PG, json(atrasado, "customer.updated", "Customer", 7L, cliente(), T1));

        assertEquals("OBSOLETO", resultado(troca));
        assertTrue(processados.registrados().contains(atrasado));
        assertEquals(VerificadorDuplicata.DUPLICADO,
                resultado(enviar(PG, json(atrasado, "customer.updated", "Customer", 7L, cliente(), T1))));
    }

    @Test
    void evento_invalido_nao_e_registrado() {
        UUID eventId = UUID.randomUUID();

        enviar(PG, json(eventId, "customer.merged", "Customer", 7L, cliente(), T1));             // eventType
        enviar(PG, json(eventId, "card.created", "Card", 3L, Map.of("number", "1"), T1));         // entityType
        enviar(PG, json(eventId, "customer.created", "Customer", 7L, Map.of("name", "Ana"), T1)); // dados
        enviar(PG, "{malformado");                                                                 // envelope

        assertTrue(processados.registrados().isEmpty());
        assertEquals(4, logRota.textos(Level.WARNING).size(), logRota.registros.toString());
        verify(escritor, never()).escrever(anyList());

        // o mesmo eventId, agora com um evento válido, é processado normalmente
        assertEquals("APLICADO", resultado(enviar(PG, clienteCriado(eventId))));
    }

    @Test
    void evento_do_canal_da_api_nao_e_registrado() {
        // o mesmo JSON (mesmo eventId) entregue duas vezes
        String daApi = JsonEventos.paraJson(CrudOperation.daApi("card.created", "Card",
                UUID.randomUUID().toString(), UUID.randomUUID(), Map.of("number", "4111")));

        enviar(Canais.NEO_EVENTS, daApi);
        enviar(Canais.NEO_EVENTS, daApi);

        assertTrue(processados.registrados().isEmpty());
        assertTrue(logVerificador.registros.isEmpty(), "o receptor não é consultado fora de spd.pg.events");
    }

    @Test
    void dois_eventos_diferentes_sao_ambos_processados_e_registrados() {
        UUID primeiro = UUID.randomUUID();
        UUID segundo = UUID.randomUUID();

        enviar(PG, clienteCriado(primeiro));
        enviar(PG, json(segundo, "customer.updated", "Customer", 7L, cliente(), T1.plusSeconds(1)));

        verify(escritor, times(2)).escrever(anyList());
        assertEquals(Set.of(primeiro, segundo), processados.registrados());
    }

    @Test
    void event_id_em_maiusculas_conta_como_o_mesmo_evento() {
        UUID eventId = UUID.randomUUID();
        String minusculas = clienteCriado(eventId);
        String maiusculas = minusculas.replace(eventId.toString(), eventId.toString().toUpperCase());
        assertTrue(maiusculas.contains(eventId.toString().toUpperCase()), maiusculas);

        enviar(PG, minusculas);
        Exchange segunda = enviar(PG, maiusculas);

        // o ValidadorEnvelope já converte o eventId em UUID; o header sai na forma canônica (minúsculas)
        assertEquals(eventId.toString(), segunda.getMessage().getHeader(ValidadorEnvelope.HEADER_EVENT_ID));
        assertEquals(VerificadorDuplicata.DUPLICADO, resultado(segunda));
        verify(escritor, times(1)).escrever(anyList());
    }

    @Test
    void falha_ao_registrar_e_tratada_pela_on_exception_sem_derrubar_a_rota() throws Exception {
        camel.close();
        logVerificador.close();
        logRota.close();
        RepositorioEventosProcessados quebrado = mock(RepositorioEventosProcessados.class);
        when(quebrado.registrar(any())).thenThrow(new EventosProcessadosException("PostgreSQL fora do ar"));
        CamelContext outro = new DefaultCamelContext();
        try (CapturaLog log = new CapturaLog(RotaRoteamento.class)) {
            outro.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, quebrado,
                FalhasParaTeste.SEM_ATRASO, new FalhasParaTeste().encaminhador()));
            outro.start();
            Exchange troca = outro.createProducerTemplate().request(EscutaRedis.DESTINO, t -> {
                t.getMessage().setBody(clienteCriado(UUID.randomUUID()));
                t.getMessage().setHeader(EscutaRedis.HEADER_CANAL, PG);
            });

            assertNull(troca.getException());
            assertTrue(log.textos(Level.WARNING).get(0).contains("PostgreSQL fora do ar"), log.registros.toString());
            assertTrue(outro.getRouteController().getRouteStatus(RotaRoteamento.ID_PG_PARA_NEO).isStarted());
        } finally {
            outro.close();
            // devolve o estado esperado pelo @AfterEach
            logVerificador = new CapturaLog(VerificadorDuplicata.class);
            logRota = new CapturaLog(RotaRoteamento.class);
        }
    }

    @Test
    void falha_ao_consultar_impede_a_escrita() throws Exception {
        camel.close();
        logVerificador.close();
        logRota.close();
        RepositorioEventosProcessados quebrado = mock(RepositorioEventosProcessados.class);
        when(quebrado.jaProcessado(any())).thenThrow(new EventosProcessadosException("PostgreSQL fora do ar"));
        CamelContext outro = new DefaultCamelContext();
        try (CapturaLog log = new CapturaLog(RotaRoteamento.class)) {
            outro.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, quebrado,
                FalhasParaTeste.SEM_ATRASO, new FalhasParaTeste().encaminhador()));
            outro.start();
            outro.createProducerTemplate().request(EscutaRedis.DESTINO, t -> {
                t.getMessage().setBody(clienteCriado(UUID.randomUUID()));
                t.getMessage().setHeader(EscutaRedis.HEADER_CANAL, PG);
            });

            verify(escritor, never()).escrever(anyList());
            verify(quebrado, never()).registrar(any());
            assertTrue(log.textos(Level.WARNING).get(0).contains("Falha ao processar evento"), log.registros.toString());
        } finally {
            outro.close();
            logVerificador = new CapturaLog(VerificadorDuplicata.class);
            logRota = new CapturaLog(RotaRoteamento.class);
        }
    }

    @Test
    void registro_que_ja_existia_e_tratado_sem_erro() {
        UUID eventId = UUID.randomUUID();
        processados.registrar(eventId);
        Exchange troca = new DefaultExchange(camel);
        troca.getMessage().setHeader(ValidadorEnvelope.HEADER_EVENT_ID, eventId.toString());

        try (CapturaLog log = new CapturaLog(RegistradorProcessado.class)) {
            new RegistradorProcessado(processados).process(troca);
            assertTrue(log.textos(Level.INFO).stream().anyMatch(t -> t.contains("já estava")), log.registros.toString());
        }
    }

    @Test
    void event_id_do_header_aceita_uuid_e_texto_e_recusa_ausente_ou_invalido() {
        UUID eventId = UUID.randomUUID();
        Exchange troca = new DefaultExchange(camel);

        troca.getMessage().setHeader(ValidadorEnvelope.HEADER_EVENT_ID, eventId);
        assertEquals(eventId, VerificadorDuplicata.eventId(troca));
        troca.getMessage().setHeader(ValidadorEnvelope.HEADER_EVENT_ID, eventId.toString().toUpperCase());
        assertEquals(eventId, VerificadorDuplicata.eventId(troca));

        troca.getMessage().removeHeader(ValidadorEnvelope.HEADER_EVENT_ID);
        assertTrue(assertThrows(EventoInvalidoException.class, () -> VerificadorDuplicata.eventId(troca))
                .getMessage().contains("ausente"));
        troca.getMessage().setHeader(ValidadorEnvelope.HEADER_EVENT_ID, "nao-e-uuid");
        assertTrue(assertThrows(EventoInvalidoException.class, () -> VerificadorDuplicata.eventId(troca))
                .getMessage().contains("não é um UUID"));
    }

    @Test
    void processadores_exigem_o_repositorio() {
        assertThrows(NullPointerException.class, () -> new VerificadorDuplicata(null));
        assertThrows(NullPointerException.class, () -> new RegistradorProcessado(null));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, null,
                FalhasParaTeste.SEM_ATRASO, new FalhasParaTeste().encaminhador()));
    }
}
