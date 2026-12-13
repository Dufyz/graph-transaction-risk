package br.ufg.inf.graphtransactionrisk.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

/**
 * Sobe a aplicação inteira contra um Neo4j real. O grafo é populado direto por Cypher, como o integrador
 * faria: a API só lê o grafo e grava decisões de risco.
 */
// Tempo limite folgado: o CI é lento e as primeiras consultas ao Neo4j são frias.
@SpringBootTest(properties = "risco.tempo-limite-ms=10000")
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class ApiIntegracaoTest {

    @Container
    @ServiceConnection
    static final Neo4jContainer NEO4J = new Neo4jContainer("neo4j:5.26-community").withoutAuthentication();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Neo4jClient neo4j;

    @MockitoBean
    private PublicadorRedis publicador;

    @BeforeEach
    void limpar() {
        neo4j.query("MATCH (n) DETACH DELETE n").run();
    }

    /** Cliente c1 -> contas a1 (usa o dispositivo d1) e a2; transação t1 de a1 para a2. */
    private void popularGrafo() {
        neo4j.query("""
                CREATE (c:Customer {id: 'c1', pgId: 1, name: 'Ana', document: '123'})
                CREATE (a1:Account {id: 'a1', pgId: 1, number: '0001', status: 'ATIVA'})
                CREATE (a2:Account {id: 'a2', pgId: 2, number: '0002', status: 'ATIVA'})
                CREATE (d:Device {id: 'd1', pgId: 1, fingerprint: 'fp-1', os: 'Android'})
                CREATE (c)-[:OWNS]->(a1)
                CREATE (a1)-[:USES_DEVICE {firstSeen: datetime(), lastSeen: datetime()}]->(d)
                CREATE (a1)-[:SENT]->(:Transaction {id: 't1', pgId: 1, amount: 9000.0, currency: 'BRL',
                        timestamp: datetime(), channel: 'PIX'})-[:RECEIVED_BY]->(a2)""").run();
    }

    private ResultActions avaliar(String corpo) throws Exception {
        return mvc.perform(post("/transactions/evaluate").contentType(MediaType.APPLICATION_JSON).content(corpo));
    }

    @Test
    void consultaClientes() throws Exception {
        popularGrafo();

        mvc.perform(get("/customers")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/customers/c1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Ana"))
                .andExpect(jsonPath("$.pgId").value(1));
        mvc.perform(get("/customers/nao-existe")).andExpect(status().isNotFound());
    }

    @Test
    void consultaContasEDispositivos() throws Exception {
        popularGrafo();

        mvc.perform(get("/accounts")).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/accounts?size=1")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/accounts/a1"))
                .andExpect(jsonPath("$.number").value("0001"))
                .andExpect(jsonPath("$.status").value("ATIVA"));
        mvc.perform(get("/accounts/nao-existe")).andExpect(status().isNotFound());

        mvc.perform(get("/devices")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/devices/d1")).andExpect(jsonPath("$.fingerprint").value("fp-1"));
        mvc.perform(get("/devices/nao-existe")).andExpect(status().isNotFound());
    }

    @Test
    void consultaTransacoesComContasOrigemEDestino() throws Exception {
        popularGrafo();

        mvc.perform(get("/transactions")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/transactions/t1"))
                .andExpect(jsonPath("$.channel").value("PIX"))
                .andExpect(jsonPath("$.contaOrigemId").value("a1"))
                .andExpect(jsonPath("$.contaDestinoId").value("a2"));
        mvc.perform(get("/transactions/nao-existe")).andExpect(status().isNotFound());
    }

    @Test
    void naoExpoeEscritaDoCadastro() throws Exception {
        String json = "{\"name\":\"x\",\"document\":\"1\"}";
        mvc.perform(post("/customers").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(put("/customers/c1").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(delete("/accounts/a1")).andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/devices").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void avaliaPontaAPontaEGravaADecisaoNoGrafo() throws Exception {
        popularGrafo();

        // Valor alto (30) + dispositivo usado pela primeira vez há instantes (20) = 50 -> REVISAR
        avaliar("""
                {"id":"t1","contaOrigemId":"a1","contaDestinoId":"a2","valor":9000,"dispositivoId":"d1"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(50))
                .andExpect(jsonPath("$.decisao").value("REVISAR"))
                .andExpect(jsonPath("$.regras", hasItem("VALOR_ALTO")))
                .andExpect(jsonPath("$.regras", hasItem("DISPOSITIVO_NOVO")))
                .andExpect(jsonPath("$.completa").value(true));

        mvc.perform(get("/transactions/t1"))
                .andExpect(jsonPath("$.score").value(50))
                .andExpect(jsonPath("$.decision").value("REVISAR"))
                .andExpect(jsonPath("$.evaluatedAt").isNotEmpty());
    }

    @Test
    void avaliarTransacaoQueNaoEstaNoGrafoNaoCriaNoSolto() throws Exception {
        popularGrafo();

        avaliar("""
                {"contaOrigemId":"a1","contaDestinoId":"a2","valor":10}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decisao").value("APROVAR"));
        avaliar("""
                {"id":"nao-sincronizada","contaOrigemId":"a1","contaDestinoId":"a2","valor":10}""")
                .andExpect(status().isOk());

        long transacoes = neo4j.query("MATCH (t:Transaction) RETURN count(t)").fetchAs(Long.class).one().orElse(-1L);
        assertEquals(1, transacoes, "só a t1 do cenário; a avaliação não cria nós");
    }

    @Test
    void investigaDispositivoCompartilhadoPeloEndpoint() throws Exception {
        popularGrafo();
        neo4j.query("""
                MATCH (a2:Account {id: 'a2'}), (d:Device {id: 'd1'})
                CREATE (a2)-[:USES_DEVICE {firstSeen: datetime(), lastSeen: datetime()}]->(d)""").run();

        mvc.perform(get("/investigation/shared-devices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].fingerprint").value("fp-1"))
                .andExpect(jsonPath("$[0].qtdContas").value(2));
        mvc.perform(get("/investigation/shared-devices/fp-1/accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[?(@.conta=='a1')].titular").value("Ana"));
    }

    @Test
    void avaliacaoDeTransacaoDoGrafoPublicaADecisao() throws Exception {
        String id = "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33";
        popularGrafo();
        neo4j.query("MATCH (t:Transaction {id: 't1'}) SET t.id = $id").bind(id).to("id").run();

        avaliar("{\"id\":\"" + id + "\",\"contaOrigemId\":\"a1\",\"contaDestinoId\":\"a2\",\"valor\":9000,"
                + "\"dispositivoId\":\"d1\"}").andExpect(status().isOk());

        ArgumentCaptor<CrudOperation> captor = ArgumentCaptor.forClass(CrudOperation.class);
        verify(publicador).publicar(captor.capture());
        CrudOperation e = captor.getValue();
        assertEquals("transaction.decided", e.eventType());
        assertEquals(id, e.payload().canonicalId());
        assertEquals(50, e.payload().data().get("score"));
        assertEquals("REVISAR", e.payload().data().get("decision"));
    }

    @Test
    void avaliacaoDeTransacaoForaDoGrafoNaoPublica() throws Exception {
        popularGrafo();

        avaliar("{\"id\":\"9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33\",\"contaOrigemId\":\"a1\","
                + "\"contaDestinoId\":\"a2\",\"valor\":10}").andExpect(status().isOk());

        verify(publicador, never()).publicar(any());
    }

    @Test
    void openApiListaTodosOsEndpoints() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("risk-api"))
                .andExpect(jsonPath("$.paths['/transactions/evaluate'].post.summary").isNotEmpty())
                .andExpect(jsonPath("$.paths['/customers'].get").exists())
                .andExpect(jsonPath("$.paths['/customers/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/accounts'].get").exists())
                .andExpect(jsonPath("$.paths['/accounts/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/devices'].get").exists())
                .andExpect(jsonPath("$.paths['/devices/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/transactions'].get").exists())
                .andExpect(jsonPath("$.paths['/transactions/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/investigation/shared-devices'].get").exists())
                .andExpect(jsonPath("$.paths['/investigation/shared-devices/{dispositivo}/accounts'].get").exists())
                .andExpect(jsonPath("$.paths['/investigation/cycles'].get").exists())
                .andExpect(jsonPath("$.paths['/investigation/mule-accounts'].get").exists());
    }
}
