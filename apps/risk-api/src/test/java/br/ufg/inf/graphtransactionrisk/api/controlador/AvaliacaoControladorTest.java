package br.ufg.inf.graphtransactionrisk.api.controlador;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.ufg.inf.graphtransactionrisk.api.repositorio.TransacaoRepositorio;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.riskengine.AvaliacaoRisco;
import br.ufg.inf.graphtransactionrisk.riskengine.Decisao;
import br.ufg.inf.graphtransactionrisk.riskengine.MotorRisco;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AvaliacaoControlador.class)
@org.springframework.context.annotation.Import(br.ufg.inf.graphtransactionrisk.api.servico.AvaliacaoServico.class)
class AvaliacaoControladorTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private MotorRisco motor;

    @MockitoBean
    private TransacaoRepositorio transacoes;

    @MockitoBean
    private PublicadorRedis publicador;

    private static final String ID = "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33";

    private void avaliarComId(String id) throws Exception {
        when(motor.avaliar(org.mockito.ArgumentMatchers.any(Transacao.class)))
                .thenReturn(new AvaliacaoRisco(id, 70, Decisao.BLOQUEAR, List.of("VALOR_ALTO", "CICLO"), true));
        mvc.perform(post("/transactions/evaluate").contentType(MediaType.APPLICATION_JSON).content(
                        "{\"id\":\"" + id + "\",\"contaOrigemId\":\"a\",\"contaDestinoId\":\"b\",\"valor\":9000}"))
                .andExpect(status().isOk());
    }

    @Test
    void publicaTransactionDecidedQuandoADecisaoFoiGravada() throws Exception {
        when(transacoes.gravarDecisao(eq(ID), eq(70), eq("BLOQUEAR"))).thenReturn(Optional.of(ID));

        avaliarComId(ID);

        ArgumentCaptor<CrudOperation> captor = ArgumentCaptor.forClass(CrudOperation.class);
        verify(publicador).publicar(captor.capture());
        CrudOperation e = captor.getValue();
        assertEquals("transaction.decided", e.eventType());
        assertEquals("RiskDecision", e.entityType());
        assertEquals(CrudOperation.Source.API, e.source());
        assertEquals(ID, e.payload().canonicalId());
        assertEquals(70, e.payload().data().get("score"));
        assertEquals("BLOQUEAR", e.payload().data().get("decision"));
        assertEquals(List.of("VALOR_ALTO", "CICLO"), e.payload().data().get("rules"));
        java.time.Instant.parse((String) e.payload().data().get("evaluatedAt"));
    }

    @Test
    void naoPublicaQuandoATransacaoNaoEstaNoGrafo() throws Exception {
        when(transacoes.gravarDecisao(eq(ID), eq(70), eq("BLOQUEAR"))).thenReturn(Optional.empty());

        avaliarComId(ID);

        verify(publicador, never()).publicar(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void naoPublicaQuandoOIdNaoEUuid() throws Exception {
        when(transacoes.gravarDecisao(eq("tx-1"), eq(70), eq("BLOQUEAR"))).thenReturn(Optional.of("tx-1"));

        avaliarComId("tx-1");

        verify(publicador, never()).publicar(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void devolveDecisaoScoreERegrasAcionadas() throws Exception {
        when(motor.avaliar(org.mockito.ArgumentMatchers.any(Transacao.class)))
                .thenReturn(new AvaliacaoRisco("tx-1", 55, Decisao.REVISAR,
                        List.of("VALOR_ALTO", "VELOCIDADE"), true));

        mvc.perform(post("/transactions/evaluate").contentType(MediaType.APPLICATION_JSON).content("""
                        {"id":"tx-1","contaOrigemId":"a","contaDestinoId":"b","valor":9000.50}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transacaoId").value("tx-1"))
                .andExpect(jsonPath("$.score").value(55))
                .andExpect(jsonPath("$.decisao").value("REVISAR"))
                .andExpect(jsonPath("$.regras[0]").value("VALOR_ALTO"))
                .andExpect(jsonPath("$.completa").value(true))
                .andExpect(header().string("Server-Timing",
                        matchesPattern("motor;dur=\\d+\\.\\d{3}, gravacao;dur=\\d+\\.\\d{3}")));

        verify(transacoes).gravarDecisao(eq("tx-1"), eq(55), eq("REVISAR"));
    }

    @Test
    void serverTimingEmMilissegundosComTresCasas() {
        assertEquals("motor;dur=12.346, gravacao;dur=0.500",
                AvaliacaoControlador.serverTiming(Duration.ofNanos(12_345_678), Duration.ofNanos(500_000)));
    }

    @Test
    void geraIdQuandoNaoInformado() throws Exception {
        when(motor.avaliar(org.mockito.ArgumentMatchers.any(Transacao.class)))
                .thenAnswer(i -> new AvaliacaoRisco(((Transacao) i.getArgument(0)).id(), 0,
                        Decisao.APROVAR, List.of(), true));

        mvc.perform(post("/transactions/evaluate").contentType(MediaType.APPLICATION_JSON).content("""
                        {"contaOrigemId":"a","contaDestinoId":"b","valor":10}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transacaoId").isNotEmpty())
                .andExpect(jsonPath("$.decisao").value("APROVAR"));
    }

    @Test
    void rejeitaRequisicaoInvalida() throws Exception {
        mvc.perform(post("/transactions/evaluate").contentType(MediaType.APPLICATION_JSON).content("""
                        {"contaOrigemId":"","contaDestinoId":"b","valor":-1}"""))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(motor, transacoes, publicador);
    }
}
