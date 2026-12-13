package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.MOMENTO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.TRANSACAO;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.decisao;
import static br.ufg.inf.graphtransactionrisk.integrador.traducao.EventosApi.evento;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.RiskDecision;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link TradutorApiRiskDecision}: puro, sem serviço nenhum. */
class TradutorApiRiskDecisionTest {

    /** Exemplo do contrato, no módulo common (a pasta de trabalho dos testes é a do módulo). */
    private static final Path EXEMPLO = Path.of("..", "..", "libs", "common", "src", "test", "resources", "eventos",
            "transaction-decided.json");
    private static final Instant AVALIADA = Instant.parse("2026-11-27T15:12:00.250Z");

    private final TradutorApiRiskDecision tradutor = new TradutorApiRiskDecision();

    private static CrudOperation decidida(Map<String, Object> dados) {
        return evento("transaction.decided", "RiskDecision", TRANSACAO, dados);
    }

    private static Map<String, Object> com(String campo, Object valor) {
        Map<String, Object> dados = new LinkedHashMap<>(decisao(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO")));
        dados.put(campo, valor);
        return dados;
    }

    private static Map<String, Object> sem(String campo) {
        Map<String, Object> dados = new LinkedHashMap<>(decisao(70, "BLOQUEAR", AVALIADA, List.of("VALOR_ALTO")));
        dados.remove(campo);
        return dados;
    }

    private DadoInvalidoException invalido(CrudOperation evento) {
        return assertThrows(DadoInvalidoException.class, () -> tradutor.traduzir(evento));
    }

    @Test
    void exemplo_do_contrato_vira_decisao_canonica_e_escrita_de_upsert() throws IOException {
        CrudOperation evento = JsonEventos.deJson(Files.readString(EXEMPLO));
        UUID transacao = UUID.fromString("9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33");

        TraducaoApi<RiskDecision> t = tradutor.paraCanonico(evento);

        assertEquals(new TraducaoApi<>(Acao.INSERIR, "RiskDecision", transacao,
                Instant.parse("2026-11-27T14:05:10.250Z"), new RiskDecision(transacao, 70, "BLOQUEAR",
                        Instant.parse("2026-11-27T14:05:10.200Z"), List.of("VALOR_ALTO", "CICLO"))), t);

        EscritaNegocio e = tradutor.paraPostgres(t);
        assertEquals("RiskDecision", e.entityType());
        assertEquals(Acao.INSERIR, e.acao());
        assertEquals(transacao, e.canonicalId());
        assertEquals(Instant.parse("2026-11-27T14:05:10.250Z"), e.occurredAt());
        assertEquals(List.of("score", "decision", "evaluated_at"), List.copyOf(e.campos().keySet()));
        assertEquals(70, e.campos().get("score"));
        assertEquals("BLOQUEAR", e.campos().get("decision"));
        assertEquals(Instant.parse("2026-11-27T14:05:10.200Z"), e.campos().get("evaluated_at"));
        assertEquals(Map.of("transaction_id", new Referencia("Transaction", transacao)), e.chaves());
        assertNull(e.endereco());
        assertEquals(List.of("VALOR_ALTO", "CICLO"), e.regras());
    }

    @Test
    void aceita_so_transaction_decided_de_risk_decision() {
        assertEquals("RiskDecision", tradutor.entityType());
        assertEquals(Set.of("transaction.decided"), tradutor.eventTypes());
    }

    @Test
    void rules_ausente_nulo_ou_vazio_e_nenhuma_regra() {
        assertEquals(List.of(), tradutor.traduzir(decidida(decisao(0, "APROVAR", AVALIADA, null))).regras());
        assertEquals(List.of(), tradutor.traduzir(decidida(com("rules", null))).regras());
        assertEquals(List.of(), tradutor.traduzir(decidida(com("rules", List.of()))).regras());
    }

    @Test
    void rules_sem_repetidos_nem_brancos_na_ordem_da_primeira_ocorrencia() {
        List<Object> regras = new ArrayList<>(Arrays.asList("CICLO", " VALOR_ALTO ", "", "   ", null, "CICLO",
                "TEMPO_ESGOTADO", "VALOR_ALTO"));

        EscritaNegocio e = tradutor.traduzir(decidida(com("rules", regras)));

        assertEquals(List.of("CICLO", "VALOR_ALTO", "TEMPO_ESGOTADO"), e.regras(),
                "TEMPO_ESGOTADO é mantido: quem o separa do catálogo é o escritor");
    }

    @Test
    void rules_que_nao_e_lista_ou_tem_objetos_e_invalido() {
        assertTrue(invalido(decidida(com("rules", "VALOR_ALTO"))).getMessage().contains("rules"));
        assertTrue(invalido(decidida(com("rules", List.of(Map.of("code", "CICLO"))))).getMessage().contains("rules"));
        assertTrue(invalido(decidida(com("rules", List.of(List.of("CICLO"))))).getMessage().contains("rules"));
    }

    @Test
    void score_nos_limites_e_em_formatos_inteiros_e_aceito() {
        assertEquals(0, tradutor.traduzir(decidida(com("score", 0))).campos().get("score"));
        assertEquals(100, tradutor.traduzir(decidida(com("score", 100))).campos().get("score"));
        assertEquals(70, tradutor.traduzir(decidida(com("score", 70L))).campos().get("score"));
        assertEquals(70, tradutor.traduzir(decidida(com("score", 70.0))).campos().get("score"));
        assertEquals(70, tradutor.traduzir(decidida(com("score", " 70 "))).campos().get("score"));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 101, 1000})
    void score_fora_de_0_a_100_e_invalido(int score) {
        DadoInvalidoException erro = invalido(decidida(com("score", score)));
        assertTrue(erro.getMessage().contains("score deveria estar entre 0 e 100"), erro.getMessage());
    }

    @Test
    void score_nao_inteiro_ou_ausente_e_invalido() {
        assertTrue(invalido(decidida(com("score", 70.5))).getMessage().contains("inteiro inválido em score"));
        assertTrue(invalido(decidida(com("score", "setenta"))).getMessage().contains("inteiro inválido em score"));
        assertTrue(invalido(decidida(sem("score"))).getMessage().contains("score"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"APROVADO", "bloquear", "REVISADO", "NEGAR"})
    void decision_fora_dos_tres_valores_e_invalida(String valor) {
        DadoInvalidoException erro = invalido(decidida(com("decision", valor)));
        assertTrue(erro.getMessage().contains("APROVAR, REVISAR ou BLOQUEAR"), erro.getMessage());
    }

    @Test
    void as_tres_decisoes_sao_aceitas() {
        for (String valor : List.of("APROVAR", "REVISAR", "BLOQUEAR")) {
            assertEquals(valor, tradutor.traduzir(decidida(com("decision", valor))).campos().get("decision"));
        }
    }

    @Test
    void decision_ou_evaluated_at_ausente_ou_data_invalida_e_invalido() {
        assertTrue(invalido(decidida(sem("decision"))).getMessage().contains("decision"));
        assertTrue(invalido(decidida(sem("evaluatedAt"))).getMessage().contains("evaluatedAt"));
        assertTrue(invalido(decidida(com("evaluatedAt", "ontem"))).getMessage().contains("evaluatedAt"));
    }

    @Test
    void canonical_id_ausente_ou_que_nao_e_uuid_e_invalido() {
        Map<String, Object> dados = decisao(70, "BLOQUEAR", AVALIADA, null);
        assertTrue(invalido(evento("transaction.decided", "RiskDecision", null, dados)).getMessage()
                .contains("payload.canonicalId"));
        CrudOperation idInvalido = new CrudOperation(UUID.randomUUID(), "transaction.decided", "RiskDecision", 1,
                MOMENTO, CrudOperation.Source.API, UUID.randomUUID(), new CrudOperation.Payload(null, "tx-15", dados));
        assertTrue(invalido(idInvalido).getMessage().contains("UUID inválido em payload.canonicalId"));
    }

    @Test
    void event_type_ou_entity_type_errados_sao_recusados() {
        Map<String, Object> dados = decisao(70, "BLOQUEAR", AVALIADA, null);
        assertTrue(invalido(evento("transaction.reviewed", "RiskDecision", TRANSACAO, dados)).getMessage()
                .contains("não é tratado pelo tradutor da API de RiskDecision"));
        assertTrue(invalido(evento("transaction.created", "RiskDecision", TRANSACAO, dados)).getMessage()
                .contains("não é tratado"));
        assertTrue(invalido(evento("transaction.decided", "Transaction", TRANSACAO, dados)).getMessage()
                .contains("não é tratado"));
    }

    @Test
    void evento_do_desktop_e_recusado() {
        CrudOperation doDesktop = CrudOperation.doDesktop("transaction.decided", "RiskDecision", 1001L,
                decisao(70, "BLOQUEAR", AVALIADA, null));
        assertTrue(invalido(doDesktop).getMessage().contains("source deveria ser api"));
    }
}
