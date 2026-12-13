package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import static br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria.uuid;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.revisao;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.ConfiguracaoFalhas;

import br.ufg.inf.graphtransactionrisk.integrador.falhas.EncaminhadorDlq;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.StatusDeadLetter;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorCustomer;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

/**
 * Camel de verdade com os tradutores reais, mapeador e eventos processados em memória e escritor Neo4j
 * simulado. Cada envio gera um eventId novo; o receptor idempotente é coberto em {@link ReceptorIdempotenteTest}.
 */
class RotaRoteamentoTest {

    private static final String PG = Canais.PG_EVENTS;
    private static final Instant T1 = Instant.parse("2026-11-27T14:00:00Z");

    private final CamelContext camel = new DefaultCamelContext();
    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final EscritorNeo4j escritor = mock(EscritorNeo4j.class);
    private final RepositorioEventosProcessadosEmMemoria processados = new RepositorioEventosProcessadosEmMemoria();
    private final FalhasParaTeste dlq = new FalhasParaTeste();
    private ProducerTemplate produtor;
    private CapturaLog log;

    @BeforeEach
    void subir() throws Exception {
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, escritor, processados,
                FalhasParaTeste.SEM_ATRASO, dlq.encaminhador()));
        camel.start();
        produtor = camel.createProducerTemplate();
        log = new CapturaLog(RotaRoteamento.class);
    }

    @AfterEach
    void fechar() throws Exception {
        log.close();
        camel.close();
    }

    private Exchange enviar(String canal, String json) {
        return produtor.request(EscutaRedis.DESTINO, troca -> {
            troca.getMessage().setBody(json);
            troca.getMessage().setHeader(EscutaRedis.HEADER_CANAL, canal);
        });
    }

    private static String json(String tipo, String entidade, Long pgId, Map<String, Object> dados, Instant quando) {
        return JsonEventos.paraJson(CrudOperation.doDesktop(UUID.randomUUID(), quando, tipo, entidade, pgId, dados));
    }

    @SuppressWarnings("unchecked")
    private List<ComandoNeo4j> escritoUmaVez() {
        ArgumentCaptor<List<ComandoNeo4j>> captor = ArgumentCaptor.forClass(List.class);
        verify(escritor, times(1)).escrever(captor.capture());
        return captor.getValue();
    }

    private void rotasContinuamNoAr() {
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_ENTRADA).isStarted());
        assertTrue(camel.getRouteController().getRouteStatus(RotaRoteamento.ID_PG_PARA_NEO).isStarted());
    }

    static Stream<Arguments> eventosDoDesktop() {
        return Stream.of(
                Arguments.of("customer.created", "Customer", 7L, cliente(), "MERGE (c:Customer {id: $id})", "Customer", 7L),
                Arguments.of("customer.updated", "Customer", 7L, cliente(), "MERGE (c:Customer {id: $id})", "Customer", 7L),
                Arguments.of("customer.deleted", "Customer", 7L, Map.of(), "MATCH (n:Customer {id: $id}) DETACH DELETE n", "Customer", 7L),
                Arguments.of("account.created", "Account", 42L, conta(), "MERGE (a:Account {id: $id})", "Account", 42L),
                Arguments.of("account.updated", "Account", 42L, conta(), "MERGE (a:Account {id: $id})", "Account", 42L),
                Arguments.of("account.deleted", "Account", 42L, Map.of(), "MATCH (n:Account {id: $id}) DETACH DELETE n", "Account", 42L),
                Arguments.of("device.created", "Device", 13L, dispositivo(), "MERGE (dv:Device {id: $id})", "Device", 13L),
                Arguments.of("device.updated", "Device", 13L, dispositivo(), "MERGE (dv:Device {id: $id})", "Device", 13L),
                Arguments.of("device.deleted", "Device", 13L, Map.of(), "MATCH (n:Device {id: $id}) DETACH DELETE n", "Device", 13L),
                Arguments.of("account_device.linked", "AccountDevice", null, uso(), "MERGE (a)-[u:USES_DEVICE]->(dv)", "Account", 42L),
                Arguments.of("account_device.unlinked", "AccountDevice", null, uso(), "DELETE u", "Account", 42L),
                Arguments.of("transaction.created", "Transaction", 1001L, transacao(), "MERGE (t:Transaction {id: $id})", "Transaction", 1001L),
                Arguments.of("transaction.reviewed", "RiskDecision", 1001L, revisao(), "SET t.decision = $decision", "Transaction", 1001L));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("eventosDoDesktop")
    void cada_evento_do_desktop_chega_ao_tradutor_certo_e_e_escrito(String tipo, String entidade, Long pgId,
                                                                    Map<String, Object> dados, String trechoCypher,
                                                                    String entidadeDoId, long pgIdDoId) {
        Exchange troca = enviar(PG, json(tipo, entidade, pgId, dados, T1));

        assertNull(troca.getException());
        List<ComandoNeo4j> comandos = escritoUmaVez();
        assertEquals(1, comandos.size());
        assertTrue(comandos.get(0).cypher().contains(trechoCypher), comandos.get(0).cypher());
        String chaveId = "AccountDevice".equals(entidade) ? "accountId" : "id";
        assertEquals(uuid(entidadeDoId, pgIdDoId).toString(), comandos.get(0).params().get(chaveId));
        assertEquals("APLICADO", troca.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
        assertTrue(log.textos(Level.WARNING).isEmpty(), log.textos(Level.WARNING).toString());
    }

    @Test
    void canal_da_api_nao_chega_aos_tradutores_do_desktop() {
        // esta rota foi montada sem tradutores da API: o evento de spd.neo.events é inválido
        String daApi = JsonEventos.paraJson(CrudOperation.daApi("card.created", "Card",
                UUID.randomUUID().toString(), UUID.randomUUID(), Map.of("number", "4111")));

        Exchange troca = enviar(Canais.NEO_EVENTS, daApi);

        assertNull(troca.getException());
        verify(escritor, never()).escrever(anyList());
        assertTrue(ids.criados.isEmpty());
        assertEquals(StatusDeadLetter.INVALIDO, dlq.repositorio.todas().get(0).status());
        assertTrue(dlq.repositorio.todas().get(0).erro().contains("Card sem tradutor"),
                dlq.repositorio.todas().get(0).erro());
    }

    @Test
    void canal_desconhecido_e_so_registrado() {
        enviar("outro.canal", json("customer.created", "Customer", 7L, cliente(), T1));
        assertTrue(log.textos(Level.INFO).stream()
                .anyMatch(t -> t.contains("outro.canal") && t.contains("sem tratamento nesta versão")), log.registros.toString());
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void evento_do_desktop_publicado_em_canal_desconhecido_tambem_nao_e_tratado() {
        enviar("outro.canal", json("customer.created", "Customer", 7L, cliente(), T1));
        verify(escritor, never()).escrever(anyList());
    }

    static Stream<Arguments> eventosInvalidos() {
        String valido = json("customer.created", "Customer", 7L, cliente(), T1);
        return Stream.of(
                Arguments.of("JSON malformado", "{malformado"),
                Arguments.of("corpo vazio", ""),
                Arguments.of("null", "null"),
                Arguments.of("schemaVersion 0", valido.replace("\"schemaVersion\":1", "\"schemaVersion\":0")),
                Arguments.of("schemaVersion 2", valido.replace("\"schemaVersion\":1", "\"schemaVersion\":2")),
                Arguments.of("occurredAt inválido", valido.replace("2026-11-27T14:00:00Z", "ontem")),
                Arguments.of("source desconhecido", valido.replace("\"desktop\"", "\"planilha\"")),
                Arguments.of("eventType desconhecido", json("customer.merged", "Customer", 7L, cliente(), T1)),
                Arguments.of("entityType desconhecido", json("card.created", "Card", 3L, Map.of("number", "1"), T1)),
                Arguments.of("evento da API no canal do desktop", JsonEventos.paraJson(CrudOperation.daApi(
                        "customer.created", "Customer", UUID.randomUUID().toString(), UUID.randomUUID(), cliente()))),
                Arguments.of("campo obrigatório ausente", json("customer.created", "Customer", 7L,
                        Map.of("name", "Ana"), T1)),
                Arguments.of("pgId ausente", json("account.deleted", "Account", null, Map.of(), T1)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("eventosInvalidos")
    void evento_invalido_cai_na_on_exception_sem_derrubar_a_rota_e_sem_escrever(String caso, String json) {
        Exchange troca = enviar(PG, json);

        assertNull(troca.getException(), "a onException trata e envia para a DLQ");
        verify(escritor, never()).escrever(anyList());
        List<String> avisos = log.textos(Level.WARNING);
        assertEquals(1, avisos.size(), log.registros.toString());
        assertTrue(avisos.get(0).contains("Evento inválido, sem retry"), avisos.get(0));
        assertEquals(1, dlq.repositorio.todas().size());
        assertEquals(StatusDeadLetter.INVALIDO, dlq.repositorio.todas().get(0).status());
        assertEquals(json, dlq.repositorio.todas().get(0).evento());
        rotasContinuamNoAr();

        // a rota segue funcionando para o próximo evento
        enviar(PG, json("customer.created", "Customer", 8L, cliente(), T1));
        verify(escritor, times(1)).escrever(anyList());
    }

    @Test
    void aviso_traz_o_event_id_quando_o_envelope_e_valido() {
        UUID eventId = UUID.randomUUID();
        String json = JsonEventos.paraJson(CrudOperation.doDesktop(eventId, T1, "customer.merged", "Customer", 7L, cliente()));

        enviar(PG, json);

        String aviso = log.textos(Level.WARNING).get(0);
        assertTrue(aviso.contains("eventId=" + eventId), aviso);
        assertTrue(aviso.contains("customer.merged"), aviso);
        assertTrue(aviso.contains("canal=spd.pg.events"), aviso);
    }

    @Test
    void aviso_sem_envelope_valido_diz_event_id_desconhecido_e_mostra_o_inicio_do_json() {
        enviar(PG, "{" + "y".repeat(1000));

        String aviso = log.textos(Level.WARNING).get(0);
        assertTrue(aviso.contains("eventId=desconhecido"), aviso);
        assertTrue(aviso.contains("{" + "y".repeat(199) + "..."), aviso);
        assertTrue(!aviso.contains("y".repeat(200)), "JSON deveria estar truncado");
    }

    @Test
    void falha_na_escrita_e_registrada_e_descartada_sem_derrubar_a_rota() {
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(escritor).escrever(anyList());

        Exchange troca = enviar(PG, json("customer.created", "Customer", 7L, cliente(), T1));

        assertNull(troca.getException());
        String aviso = log.textos(Level.WARNING).get(0);
        assertTrue(aviso.contains("Falha ao processar evento") && aviso.contains("Neo4j fora do ar"), aviso);
        verify(escritor, times(1 + FalhasParaTeste.SEM_ATRASO.retryMax())).escrever(anyList());
        assertEquals(StatusDeadLetter.PENDENTE, dlq.repositorio.todas().get(0).status());
        rotasContinuamNoAr();

        // como a escrita falhou, last_occurred_at não avançou: o mesmo evento pode ser aplicado depois
        org.mockito.Mockito.reset(escritor);
        Exchange repetido = enviar(PG, json("customer.created", "Customer", 7L, cliente(), T1));
        assertEquals("APLICADO", repetido.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
    }

    @Test
    void updated_mais_antigo_que_o_ultimo_aplicado_e_descartado() {
        Instant t2 = T1.plusSeconds(60);
        enviar(PG, json("customer.updated", "Customer", 7L, cliente(), t2));

        try (CapturaLog logAplicador = new CapturaLog(AplicadorEscrita.class)) {
            Exchange atrasado = enviar(PG, json("customer.updated", "Customer", 7L, cliente(), T1));

            assertEquals("OBSOLETO", atrasado.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
            assertTrue(logAplicador.textos(Level.INFO).stream().anyMatch(t -> t.contains("mais antigo")),
                    logAplicador.registros.toString());
        }
        verify(escritor, times(1)).escrever(anyList());
    }

    @Test
    void updated_atrasado_nao_ressuscita_cliente_excluido() {
        enviar(PG, json("customer.deleted", "Customer", 7L, Map.of(), T1.plusSeconds(60)));
        Exchange atrasado = enviar(PG, json("customer.updated", "Customer", 7L, cliente(), T1));

        assertEquals("OBSOLETO", atrasado.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
        assertTrue(escritoUmaVez().get(0).cypher().contains("DETACH DELETE"));
    }

    @Test
    void account_device_nao_passa_pelo_controle_de_ordem() {
        enviar(PG, json("account_device.linked", "AccountDevice", null, uso(), T1.plusSeconds(60)));
        enviar(PG, json("account_device.linked", "AccountDevice", null, uso(), T1));

        verify(escritor, times(2)).escrever(anyList());
    }

    @Test
    void conta_antes_do_cliente_usa_o_mesmo_uuid_do_cliente_quando_ele_chega() {
        enviar(PG, json("account.created", "Account", 42L, conta(), T1));
        enviar(PG, json("customer.created", "Customer", 7L, cliente(), T1));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ComandoNeo4j>> captor = ArgumentCaptor.forClass(List.class);
        verify(escritor, times(2)).escrever(captor.capture());
        assertEquals(captor.getAllValues().get(0).get(0).params().get("customerId"),
                captor.getAllValues().get(1).get(0).params().get("id"));
    }

    @Test
    void dois_tradutores_para_a_mesma_entidade_e_erro_de_configuracao() {
        ConfiguracaoFalhas f = FalhasParaTeste.SEM_ATRASO;
        EncaminhadorDlq d = dlq.encaminhador();
        assertThrows(IllegalArgumentException.class, () -> new RotaRoteamento(
                List.of(new TradutorCustomer(), new TradutorCustomer()), ids, escritor, processados, f, d));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(List.of(), null, escritor, processados, f, d));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(List.of(), ids, null, processados, f, d));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(List.of(), ids, escritor, processados, null, d));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(List.of(), ids, escritor, processados, f, null));
    }

    @Test
    void processadores_exigem_dependencias() {
        assertThrows(NullPointerException.class, () -> new AplicadorEscrita(null, escritor));
        assertThrows(NullPointerException.class, () -> new AplicadorEscrita(ids, null));
        assertThrows(NullPointerException.class, () -> new ProcessadorTraducao<>(null, ids));
        assertThrows(NullPointerException.class, () -> new ProcessadorTraducao<>(new TradutorCustomer(), null));
        verify(escritor, never()).escrever(any());
    }

    @Test
    void revisao_que_chega_antes_da_transacao_nao_torna_a_criacao_obsoleta() {
        Exchange revisada = enviar(PG, json("transaction.reviewed", "RiskDecision", 1001L, revisao(),
                T1.plusSeconds(60)));
        Exchange criada = enviar(PG, json("transaction.created", "Transaction", 1001L, transacao(), T1));

        assertEquals("APLICADO", revisada.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
        assertEquals("APLICADO", criada.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO));
        verify(escritor, times(2)).escrever(anyList());
    }
}
