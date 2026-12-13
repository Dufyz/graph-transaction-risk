package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CLIENTE;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_A;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.CONTA_B;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.DISPOSITIVO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.TRANSACAO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.cliente;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.clienteSemEndereco;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.conta;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.decisao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.dispositivo;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.transacao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.uso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import br.ufg.inf.graphtransactionrisk.common.evento.Canais;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.DeadLetter;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.FalhasParaTeste;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.Reprocessador;
import br.ufg.inf.graphtransactionrisk.integrador.falhas.StatusDeadLetter;
import br.ufg.inf.graphtransactionrisk.integrador.idempotencia.RepositorioEventosProcessadosEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.EscritorNeo4j;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritorNegocioEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.NegocioException;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.RestricaoNegocioException;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.TradutorApiCustomer;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.Tradutores;
import java.sql.SQLException;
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
import org.apache.camel.support.DefaultExchange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Rota {@value RotaRoteamento#ID_NEO_PARA_PG} sem serviços: Camel de verdade, tradutores reais da
 * API, escritor de negócio e eventos processados em memória, escritor Neo4j simulado e dead-letter
 * em memória (retry sem espera).
 */
class RotaNeoParaPgTest {

    private static final Instant T1 = Instant.parse("2026-11-27T15:10:00Z");

    private final CamelContext camel = new DefaultCamelContext();
    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final EscritorNeo4j neo4j = mock(EscritorNeo4j.class);
    private final EscritorNegocioEmMemoria negocio = new EscritorNegocioEmMemoria();
    private final RepositorioEventosProcessadosEmMemoria processados = new RepositorioEventosProcessadosEmMemoria();
    private final FalhasParaTeste dlq = new FalhasParaTeste();
    private ProducerTemplate produtor;
    private CapturaLog logRota;

    @BeforeEach
    void subir() throws Exception {
        camel.addRoutes(new RotaRoteamento(Tradutores.doDesktop(), ids, neo4j, processados, FalhasParaTeste.SEM_ATRASO,
                dlq.encaminhador(), new RotaRoteamento.DependenciasApi(Tradutores.daApi(), negocio)));
        camel.start();
        produtor = camel.createProducerTemplate();
        logRota = new CapturaLog(RotaRoteamento.class);
    }

    @AfterEach
    void fechar() throws Exception {
        logRota.close();
        camel.close();
    }

    private Exchange enviar(String json) {
        return produtor.request(EscutaRedis.DESTINO, troca -> {
            troca.getMessage().setBody(json);
            troca.getMessage().setHeader(EscutaRedis.HEADER_CANAL, Canais.NEO_EVENTS);
        });
    }

    private Exchange enviar(CrudOperation evento) {
        return enviar(JsonEventos.paraJson(evento));
    }

    private static CrudOperation api(String tipo, String entidade, UUID id, Map<String, Object> dados, Instant quando) {
        return EventosApi.evento(UUID.randomUUID(), quando, tipo, entidade, id, dados);
    }

    private static String resultado(Exchange troca) {
        return troca.getMessage().getHeader(AplicadorEscrita.HEADER_RESULTADO, String.class);
    }

    private void criarCadastroCompleto() {
        assertEquals("APLICADO", resultado(enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1))));
        assertEquals("APLICADO", resultado(enviar(api("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1))));
        assertEquals("APLICADO", resultado(enviar(api("account.created", "Account", CONTA_B, conta(CLIENTE, "B-1"), T1))));
        assertEquals("APLICADO", resultado(enviar(api("device.created", "Device", DISPOSITIVO, dispositivo(), T1))));
    }

    private void rotasNoAr() {
        for (String id : List.of(RotaRoteamento.ID_ENTRADA, RotaRoteamento.ID_PG_PARA_NEO, RotaRoteamento.ID_NEO_PARA_PG)) {
            assertTrue(camel.getRouteController().getRouteStatus(id).isStarted(), id);
        }
    }

    @Test
    void customer_created_insere_no_postgres_registra_o_evento_e_grava_o_pg_id_no_no() {
        CrudOperation evento = api("customer.created", "Customer", CLIENTE, cliente(), T1);

        Exchange troca = enviar(evento);

        assertNull(troca.getException());
        assertEquals("APLICADO", resultado(troca));
        EscritorNegocioEmMemoria.Mapeamento m = negocio.mapeamento(CLIENTE);
        assertEquals("Customer", m.entityType());
        assertEquals(T1, m.lastOccurredAt());
        assertEquals("Maria Souza", negocio.linha(CLIENTE).get("name"));
        assertEquals(Map.of("street", "Rua 10", "number", "250", "city", "Goiânia", "state", "GO",
                "zip_code", "74000-000"), negocio.linha(CLIENTE).get("endereco"));
        verify(neo4j).gravarPgId("Customer", CLIENTE, m.pgId());
        verify(neo4j, never()).escrever(anyList());
        assertTrue(ids.criados.isEmpty(), "o mapeador do sentido desktop não é usado");
        assertEquals(List.of(evento.eventId()), List.copyOf(processados.registrados()));
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void as_cinco_entidades_chegam_ao_postgres_e_so_as_que_tem_no_recebem_pg_id() {
        criarCadastroCompleto();
        assertEquals("APLICADO", resultado(enviar(api("account_device.linked", "AccountDevice", null,
                uso(CONTA_A, DISPOSITIVO), T1))));
        assertEquals("APLICADO", resultado(enviar(api("transaction.created", "Transaction", TRANSACAO,
                transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1))));

        long contaA = negocio.mapeamento(CONTA_A).pgId();
        long contaB = negocio.mapeamento(CONTA_B).pgId();
        long dispositivo = negocio.mapeamento(DISPOSITIVO).pgId();
        assertEquals(negocio.mapeamento(CLIENTE).pgId(), negocio.linha(CONTA_A).get("customer_id"));
        assertEquals(Map.of("first_seen", Instant.parse("2026-11-27T15:00:00Z"),
                "last_seen", Instant.parse("2026-11-27T15:12:00Z")), negocio.vinculos().get(List.of(contaA, dispositivo)));
        Map<String, Object> tx = negocio.linha(TRANSACAO);
        assertEquals(contaA, tx.get("origin_account_id"));
        assertEquals(contaB, tx.get("destination_account_id"));
        assertEquals(dispositivo, tx.get("device_id"));
        verify(neo4j).gravarPgId("Account", CONTA_A, contaA);
        verify(neo4j).gravarPgId("Device", DISPOSITIVO, dispositivo);
        verify(neo4j).gravarPgId(eq("Transaction"), eq(TRANSACAO), anyLong());
        verify(neo4j, times(5)).gravarPgId(anyString(), any(), anyLong()); // AccountDevice não tem nó
        assertEquals(6, processados.registrados().size());
    }

    @Test
    void account_device_unlinked_remove_o_vinculo() {
        criarCadastroCompleto();
        enviar(api("account_device.linked", "AccountDevice", null, uso(CONTA_A, DISPOSITIVO), T1));
        Exchange troca = enviar(api("account_device.unlinked", "AccountDevice", null,
                Map.of("accountId", CONTA_A.toString(), "deviceId", DISPOSITIVO.toString()), T1.plusSeconds(1)));

        assertEquals("APLICADO", resultado(troca));
        assertTrue(negocio.vinculos().isEmpty());
    }

    @Test
    void updated_de_uuid_mapeado_atualiza_a_mesma_linha_e_mantem_o_endereco_se_ausente() {
        enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));
        long pgId = negocio.mapeamento(CLIENTE).pgId();
        Map<String, Object> dados = clienteSemEndereco();
        dados.put("name", "Maria Souza Lima");

        Exchange troca = enviar(api("customer.updated", "Customer", CLIENTE, dados, T1.plusSeconds(60)));

        assertEquals("APLICADO", resultado(troca));
        assertEquals(pgId, negocio.mapeamento(CLIENTE).pgId());
        assertEquals(1, negocio.quantidade("Customer"));
        assertEquals("Maria Souza Lima", negocio.linha(CLIENTE).get("name"));
        assertNotNull(negocio.linha(CLIENTE).get("endereco"));
        assertEquals(T1.plusSeconds(60), negocio.mapeamento(CLIENTE).lastOccurredAt());
    }

    @Test
    void evento_mais_antigo_e_descartado_registrado_em_log_e_ainda_grava_o_pg_id() {
        enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));
        long pgId = negocio.mapeamento(CLIENTE).pgId();
        Map<String, Object> antigo = cliente();
        antigo.put("name", "Nome antigo");

        Exchange troca;
        try (CapturaLog log = new CapturaLog(AplicadorEscritaNegocio.class)) {
            troca = enviar(api("customer.updated", "Customer", CLIENTE, antigo, T1.minusSeconds(60)));
            assertTrue(log.textos(Level.INFO).stream().anyMatch(t -> t.contains("descartado")), log.registros.toString());
        }

        assertEquals("OBSOLETO", resultado(troca));
        assertEquals("Maria Souza", negocio.linha(CLIENTE).get("name"));
        verify(neo4j, times(2)).gravarPgId("Customer", CLIENTE, pgId); // também no OBSOLETO
        assertEquals(2, processados.registrados().size(), "OBSOLETO conta como tratado");
    }

    @Test
    void evento_repetido_e_descartado_como_duplicata_sem_escrever() {
        CrudOperation evento = api("customer.created", "Customer", CLIENTE, cliente(), T1);
        enviar(evento);

        Exchange repetido = enviar(evento);

        assertEquals("DUPLICADO", resultado(repetido));
        assertEquals(1, negocio.recebidas().size());
        assertEquals(1, negocio.quantidade("Customer"));
        verify(neo4j, times(1)).gravarPgId(anyString(), any(), anyLong());
    }

    @Test
    void transacao_ja_mapeada_com_outro_event_id_e_duplicata_logica() {
        criarCadastroCompleto();
        enviar(api("transaction.created", "Transaction", TRANSACAO, transacao(CONTA_A, CONTA_B, null), T1));
        Map<String, Object> outra = transacao(CONTA_A, CONTA_B, null);
        outra.put("amount", "1.00");

        Exchange troca = enviar(api("transaction.created", "Transaction", TRANSACAO, outra, T1.plusSeconds(5)));

        assertEquals("OBSOLETO", resultado(troca));
        assertEquals(new java.math.BigDecimal("5200.00"), negocio.linha(TRANSACAO).get("amount"));
    }

    @Test
    void filho_antes_do_pai_tenta_de_novo_vai_para_a_dlq_pendente_e_converge_quando_o_pai_chega() {
        CrudOperation contaCriada = api("account.created", "Account", CONTA_A, conta(CLIENTE, "A-1"), T1);

        Exchange troca = enviar(contaCriada);

        assertNull(troca.getException());
        assertEquals(1 + FalhasParaTeste.SEM_ATRASO.retryMax(), negocio.recebidas().size(), "1 tentativa + retries");
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals(Canais.NEO_EVENTS, dl.canal());
        assertEquals(contaCriada.eventId(), dl.eventId());
        assertTrue(dl.erro().contains("EntidadeNaoSincronizadaException") && dl.erro().contains(CLIENTE.toString()),
                dl.erro());
        assertTrue(processados.registrados().isEmpty());
        assertNull(negocio.mapeamento(CONTA_A), "nenhuma linha esboço");
        rotasNoAr();

        enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));
        try (Reprocessador reprocessador = new Reprocessador(dlq.repositorio, camel, 10)) {
            assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());
        }

        assertEquals(StatusDeadLetter.REPROCESSADO, dlq.repositorio.linha(dl.id()).status());
        assertEquals(negocio.mapeamento(CLIENTE).pgId(), negocio.linha(CONTA_A).get("customer_id"));
        verify(neo4j).gravarPgId("Account", CONTA_A, negocio.mapeamento(CONTA_A).pgId());
        assertTrue(processados.registrados().contains(contaCriada.eventId()));
    }

    @Test
    void updated_antes_do_created_tambem_e_transitorio() {
        enviar(api("customer.updated", "Customer", CLIENTE, cliente(), T1));

        assertEquals(StatusDeadLetter.PENDENTE, dlq.repositorio.todas().get(0).status());
        assertEquals(4, dlq.repositorio.todas().get(0).tentativas());
    }

    @Test
    void deleted_de_uuid_nunca_sincronizado_nao_tem_o_que_excluir_e_nao_grava_pg_id() {
        Exchange troca = enviar(api("customer.deleted", "Customer", CLIENTE, Map.of(), T1));

        assertEquals("OBSOLETO", resultado(troca));
        verify(neo4j, never()).gravarPgId(anyString(), any(), anyLong());
        assertEquals(1, processados.registrados().size());
    }

    @Test
    void deleted_remove_a_linha_e_mantem_o_mapeamento() {
        enviar(api("device.created", "Device", DISPOSITIVO, dispositivo(), T1));

        Exchange troca = enviar(api("device.deleted", "Device", DISPOSITIVO, Map.of(), T1.plusSeconds(1)));

        assertEquals("APLICADO", resultado(troca));
        assertNull(negocio.linha(DISPOSITIVO));
        assertNotNull(negocio.mapeamento(DISPOSITIVO));
        // um updated atrasado não ressuscita o dispositivo
        assertEquals("OBSOLETO", resultado(enviar(api("device.updated", "Device", DISPOSITIVO, dispositivo(), T1))));
    }

    @Test
    void falha_ao_gravar_o_pg_id_depois_do_commit_e_completada_no_reprocessamento_como_obsoleto() {
        doThrow(new IllegalStateException("Neo4j fora do ar")).when(neo4j).gravarPgId(anyString(), any(), anyLong());
        CrudOperation evento = api("customer.created", "Customer", CLIENTE, cliente(), T1);

        enviar(evento);

        // a linha foi commitada no PostgreSQL; só o SET do pgId falhou (1 + 3 retentativas, só desse passo)
        long pgId = negocio.mapeamento(CLIENTE).pgId();
        assertEquals(1, negocio.recebidas().size(), "o retry do Camel repete só o passo que falhou");
        verify(neo4j, times(4)).gravarPgId("Customer", CLIENTE, pgId);
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertTrue(processados.registrados().isEmpty());

        reset(neo4j);
        try (Reprocessador reprocessador = new Reprocessador(dlq.repositorio, camel, 10)) {
            assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());
        }

        // a reentrega vê o UUID mapeado com o mesmo occurredAt (OBSOLETO) e mesmo assim grava o pgId
        assertEquals(2, negocio.recebidas().size());
        verify(neo4j).gravarPgId("Customer", CLIENTE, pgId);
        assertEquals(StatusDeadLetter.REPROCESSADO, dlq.repositorio.linha(dl.id()).status());
        assertEquals(List.of(evento.eventId()), List.copyOf(processados.registrados()));
        assertEquals(1, negocio.quantidade("Customer"));
    }

    @Test
    void falha_passageira_ao_gravar_o_pg_id_e_resolvida_pelo_retry() {
        doThrow(new IllegalStateException("soluço")).doNothing().when(neo4j).gravarPgId(anyString(), any(), anyLong());

        Exchange troca = enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));

        assertEquals("APLICADO", resultado(troca));
        verify(neo4j, times(2)).gravarPgId(anyString(), any(), anyLong());
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void violacao_de_restricao_nao_tem_retry_e_vai_para_a_dlq_pendente() {
        negocio.falharCom(new RestricaoNegocioException("document duplicado",
                new SQLException("duplicate key value violates unique constraint", "23505")), 1);

        enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));

        assertEquals(1, negocio.recebidas().size(), "sem retry");
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals(1, dl.tentativas());
        assertTrue(dl.erro().contains("RestricaoNegocioException"), dl.erro());
    }

    @Test
    void falha_transitoria_do_postgres_tem_retry_e_se_resolve() {
        negocio.falharCom(new NegocioException("PostgreSQL fora do ar"), 2);

        Exchange troca = enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));

        assertEquals("APLICADO", resultado(troca));
        assertEquals(3, negocio.recebidas().size());
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void dado_invalido_detectado_pelo_escritor_vira_evento_invalido() {
        negocio.falharCom(new DadoInvalidoException("UUID já mapeado para Account"), 1);

        enviar(api("customer.created", "Customer", CLIENTE, cliente(), T1));

        assertEquals(1, negocio.recebidas().size());
        assertEquals(StatusDeadLetter.INVALIDO, dlq.repositorio.todas().get(0).status());
    }

    static Stream<Arguments> invalidos() {
        String valido = JsonEventos.paraJson(api("customer.created", "Customer", CLIENTE, cliente(), T1));
        return Stream.of(
                Arguments.of("entityType sem tradutor (Card)", JsonEventos.paraJson(CrudOperation.daApi(
                        "card.created", "Card", UUID.randomUUID().toString(), UUID.randomUUID(),
                        Map.of("number", "4111")))),
                Arguments.of("transaction.decided com score fora de 0–100", JsonEventos.paraJson(
                        api("transaction.decided", "RiskDecision", TRANSACAO, decisao(101, "BLOQUEAR", T1, null), T1))),
                Arguments.of("transaction.decided com decision inválida", JsonEventos.paraJson(
                        api("transaction.decided", "RiskDecision", TRANSACAO, decisao(70, "NEGAR", T1, null), T1))),
                Arguments.of("transaction.decided sem evaluatedAt", JsonEventos.paraJson(api("transaction.decided",
                        "RiskDecision", TRANSACAO, Map.of("score", 70, "decision", "BLOQUEAR"), T1))),
                Arguments.of("RiskDecision com eventType de outra rota", JsonEventos.paraJson(
                        api("transaction.reviewed", "RiskDecision", TRANSACAO, decisao(70, "BLOQUEAR", T1, null), T1))),
                Arguments.of("JSON malformado", "{malformado"),
                Arguments.of("schemaVersion 2", valido.replace("\"schemaVersion\":1", "\"schemaVersion\":2")),
                Arguments.of("evento do desktop no canal da API", JsonEventos.paraJson(CrudOperation.doDesktop(
                        "customer.created", "Customer", 7L, cliente()))),
                Arguments.of("eventType desconhecido", JsonEventos.paraJson(
                        api("customer.merged", "Customer", CLIENTE, cliente(), T1))),
                Arguments.of("customer.created sem endereço", JsonEventos.paraJson(
                        api("customer.created", "Customer", CLIENTE, clienteSemEndereco(), T1))),
                Arguments.of("canonicalId ausente", JsonEventos.paraJson(
                        api("account.created", "Account", null, conta(CLIENTE, "1"), T1))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidos")
    void evento_invalido_vai_para_a_dlq_sem_retry_sem_escrever_e_sem_derrubar_as_rotas(String caso, String json) {
        Exchange troca = enviar(json);

        assertNull(troca.getException());
        assertTrue(negocio.recebidas().isEmpty());
        verify(neo4j, never()).gravarPgId(anyString(), any(), anyLong());
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.INVALIDO, dl.status());
        assertEquals(Canais.NEO_EVENTS, dl.canal());
        assertEquals(json, dl.evento());
        assertTrue(processados.registrados().isEmpty());
        rotasNoAr();

        assertEquals("APLICADO", resultado(enviar(api("device.created", "Device", DISPOSITIVO, dispositivo(), T1))));
    }

    // --- decisão de risco (transaction.decided) ---

    private static final Instant AVALIADA = Instant.parse("2026-11-27T15:12:00Z");

    private void criarTransacao() {
        criarCadastroCompleto();
        assertEquals("APLICADO", resultado(enviar(api("transaction.created", "Transaction", TRANSACAO,
                transacao(CONTA_A, CONTA_B, DISPOSITIVO), T1))));
        reset(neo4j);
    }

    private static CrudOperation decidida(int score, String decisao, Instant avaliadaEm, List<String> regras) {
        return api("transaction.decided", "RiskDecision", TRANSACAO, decisao(score, decisao, avaliadaEm, regras),
                avaliadaEm.plusMillis(50));
    }

    @Test
    void decisao_nova_e_gravada_registrada_e_nao_toca_o_neo4j() {
        criarTransacao();
        negocio.cadastrarRegras("VALOR_ALTO", "CICLO");
        CrudOperation evento = decidida(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "CICLO"));

        Exchange troca = enviar(evento);

        assertNull(troca.getException());
        assertEquals("APLICADO", resultado(troca));
        assertEquals(Map.of("score", 70, "decision", "BLOQUEAR", "evaluated_at", AVALIADA), negocio.decisao(TRANSACAO));
        assertEquals(List.of("VALOR_ALTO", "CICLO"), negocio.regrasDaDecisao(TRANSACAO));
        assertEquals(T1, negocio.mapeamento(TRANSACAO).lastOccurredAt(), "last_occurred_at da transação não muda");
        verify(neo4j, never()).gravarPgId(anyString(), any(), anyLong());
        verify(neo4j, never()).escrever(anyList());
        assertTrue(processados.registrados().contains(evento.eventId()));
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void decisao_repetida_nao_duplica_e_a_mais_antiga_e_descartada() {
        criarTransacao();
        negocio.cadastrarRegras("VALOR_ALTO", "CICLO", "VELOCIDADE");
        CrudOperation primeira = decidida(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "CICLO"));
        enviar(primeira);

        assertEquals("DUPLICADO", resultado(enviar(primeira)), "mesmo eventId");
        assertEquals("OBSOLETO", resultado(enviar(decidida(10, "APROVAR", AVALIADA, List.of()))),
                "mesmo evaluatedAt, outro eventId");
        assertEquals("OBSOLETO", resultado(enviar(decidida(25, "APROVAR", AVALIADA.minusSeconds(1),
                List.of("VELOCIDADE")))), "avaliação mais antiga");
        assertEquals(70, negocio.decisao(TRANSACAO).get("score"));
        assertEquals(List.of("VALOR_ALTO", "CICLO"), negocio.regrasDaDecisao(TRANSACAO));

        assertEquals("APLICADO", resultado(enviar(decidida(25, "APROVAR", AVALIADA.plusSeconds(1),
                List.of("VELOCIDADE")))), "avaliação mais recente vence");
        assertEquals("APROVAR", negocio.decisao(TRANSACAO).get("decision"));
        assertEquals(List.of("VELOCIDADE"), negocio.regrasDaDecisao(TRANSACAO), "regras regravadas");
        verify(neo4j, never()).gravarPgId(anyString(), any(), anyLong());
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void decisao_antes_da_transacao_tenta_de_novo_vai_para_a_dlq_pendente_e_converge() {
        negocio.cadastrarRegras("VALOR_ALTO");
        CrudOperation evento = decidida(30, "APROVAR", AVALIADA, List.of("VALOR_ALTO"));

        Exchange troca = enviar(evento);

        assertNull(troca.getException());
        assertEquals(1 + FalhasParaTeste.SEM_ATRASO.retryMax(), negocio.recebidas().size(), "1 tentativa + retries");
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertTrue(dl.erro().contains("EntidadeNaoSincronizadaException") && dl.erro().contains(TRANSACAO.toString()),
                dl.erro());
        assertTrue(processados.registrados().isEmpty());
        rotasNoAr();

        criarTransacao();
        try (Reprocessador reprocessador = new Reprocessador(dlq.repositorio, camel, 10)) {
            assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());
        }

        assertEquals(StatusDeadLetter.REPROCESSADO, dlq.repositorio.linha(dl.id()).status());
        assertEquals("APROVAR", negocio.decisao(TRANSACAO).get("decision"));
        assertTrue(processados.registrados().contains(evento.eventId()));
    }

    @Test
    void regra_fora_do_catalogo_vai_para_a_dlq_pendente_sem_retry_e_sem_escrita_parcial() {
        criarTransacao();
        negocio.cadastrarRegras("VALOR_ALTO");
        int antes = negocio.recebidas().size();
        CrudOperation evento = decidida(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO", "REGRA_NOVA"));

        enviar(evento);

        assertEquals(antes + 1, negocio.recebidas().size(), "SemRetry: uma tentativa só");
        DeadLetter dl = dlq.repositorio.todas().get(0);
        assertEquals(StatusDeadLetter.PENDENTE, dl.status());
        assertEquals(1, dl.tentativas());
        assertTrue(dl.erro().contains("RegraDesconhecidaException") && dl.erro().contains("REGRA_NOVA"), dl.erro());
        assertNull(negocio.decisao(TRANSACAO), "nem a decisão nem as ligações");
        assertNull(negocio.regrasDaDecisao(TRANSACAO));
        assertFalse(processados.registrados().contains(evento.eventId()));

        negocio.cadastrarRegras("REGRA_NOVA");
        try (Reprocessador reprocessador = new Reprocessador(dlq.repositorio, camel, 10)) {
            assertEquals(1, reprocessador.reprocessarPendentes().reprocessados());
        }
        assertEquals(StatusDeadLetter.REPROCESSADO, dlq.repositorio.linha(dl.id()).status());
        assertEquals(List.of("VALOR_ALTO", "REGRA_NOVA"), negocio.regrasDaDecisao(TRANSACAO));
    }

    @Test
    void tempo_esgotado_nao_e_regra_do_catalogo_e_a_decisao_e_gravada() {
        criarTransacao();
        negocio.cadastrarRegras("VALOR_ALTO");

        Exchange troca = enviar(decidida(40, "REVISAR", AVALIADA, List.of("VALOR_ALTO", "TEMPO_ESGOTADO")));

        assertEquals("APLICADO", resultado(troca));
        assertEquals("REVISAR", negocio.decisao(TRANSACAO).get("decision"));
        assertEquals(List.of("VALOR_ALTO"), negocio.regrasDaDecisao(TRANSACAO));
        assertTrue(dlq.repositorio.todas().isEmpty());
    }

    @Test
    void completador_nunca_grava_pg_id_de_risk_decision_mesmo_com_pg_id_conhecido() {
        Exchange troca = new DefaultExchange(camel);
        troca.getMessage().setBody(new EscritaNegocio(EscritaNegocio.RISK_DECISION, EscritaNegocio.Acao.INSERIR,
                TRANSACAO, T1, Map.of(), Map.of(), null, List.of()));
        troca.setProperty(AplicadorEscritaNegocio.PROPRIEDADE_PG_ID, 99L);

        new CompletadorPgId(neo4j).process(troca);

        verify(neo4j, never()).gravarPgId(anyString(), any(), anyLong());
    }

    @Test
    void dependencias_e_processadores_validam_os_argumentos() {
        EscritorNegocio escritor = negocio;
        assertThrows(IllegalArgumentException.class, () -> new RotaRoteamento.DependenciasApi(
                List.of(new TradutorApiCustomer(), new TradutorApiCustomer()), escritor));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento.DependenciasApi(List.of(), null));
        assertThrows(NullPointerException.class, () -> new RotaRoteamento(List.of(), ids, neo4j, processados,
                FalhasParaTeste.SEM_ATRASO, dlq.encaminhador(), null));
        assertThrows(NullPointerException.class, () -> new ProcessadorTraducaoApi<>(null));
        assertThrows(NullPointerException.class, () -> new AplicadorEscritaNegocio(null));
        assertThrows(NullPointerException.class, () -> new CompletadorPgId(null));
        assertThrows(IllegalStateException.class, () -> RotaRoteamento.DependenciasApi.nenhuma().escritor()
                .aplicar(null));
        doNothing().when(neo4j).escrever(anyList());
    }
}
