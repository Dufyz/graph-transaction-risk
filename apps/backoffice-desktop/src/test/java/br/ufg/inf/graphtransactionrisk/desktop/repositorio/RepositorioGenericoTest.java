package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Endereco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivoId;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RepositorioGenericoTest {

    private static EntityManagerFactory fabrica;

    private final List<EventoCrud> eventos = new ArrayList<>();
    private RepositorioGenerico<Cliente, Long> clientes;
    private RepositorioGenerico<Conta, Long> contas;
    private RepositorioGenerico<Dispositivo, Long> dispositivos;
    private RepositorioGenerico<Transacao, Long> transacoes;
    private RepositorioGenerico<UsoDispositivo, UsoDispositivoId> usos;

    @BeforeAll
    static void sobeBanco() {
        fabrica = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:repositorio;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
    }

    @AfterAll
    static void fecha() {
        fabrica.close();
    }

    @BeforeEach
    void preparaRepositorios() {
        PublicadorEventos publicador = eventos::add;
        clientes = new RepositorioGenerico<>(fabrica, Cliente.class, ConversoresEvento.CLIENTE, publicador);
        contas = new RepositorioGenerico<>(fabrica, Conta.class, ConversoresEvento.CONTA, publicador);
        dispositivos = new RepositorioGenerico<>(fabrica, Dispositivo.class, ConversoresEvento.DISPOSITIVO, publicador);
        transacoes = new RepositorioGenerico<>(fabrica, Transacao.class, ConversoresEvento.TRANSACAO, publicador);
        usos = new RepositorioGenerico<>(fabrica, UsoDispositivo.class, ConversoresEvento.USO_DISPOSITIVO, publicador);
    }

    private static Cliente novoCliente(String documento) {
        Endereco endereco = new Endereco();
        endereco.setStreet("Rua A");
        endereco.setNumber("1");
        endereco.setCity("Goiânia");
        endereco.setState("GO");
        endereco.setZipCode("74000-000");
        Cliente cliente = new Cliente();
        cliente.setName("Maria");
        cliente.setDocument(documento);
        cliente.setEndereco(endereco);
        return cliente;
    }

    private Conta novaConta(Cliente cliente, String numero) {
        Conta conta = new Conta();
        conta.setCliente(cliente);
        conta.setNumber(numero);
        return contas.criar(conta);
    }

    @Test
    void criaBuscaListaAtualizaEExclui() {
        Cliente criado = clientes.criar(novoCliente("doc-crud"));
        assertNotNull(criado.getId());
        assertEquals("doc-crud", clientes.buscarPorId(criado.getId()).orElseThrow().getDocument());
        assertTrue(clientes.listarTodos().stream().anyMatch(c -> c.getId().equals(criado.getId())));

        criado.setName("Maria Souza");
        assertEquals("Maria Souza", clientes.atualizar(criado).getName());
        assertEquals("Maria Souza", clientes.buscarPorId(criado.getId()).orElseThrow().getName());

        assertTrue(clientes.excluir(criado.getId()));
        assertTrue(clientes.buscarPorId(criado.getId()).isEmpty());
        assertFalse(clientes.excluir(criado.getId()));
    }

    @Test
    void publicaUmEventoPorOperacaoComOPgIdEODados() {
        Cliente cliente = clientes.criar(novoCliente("doc-eventos"));
        cliente.setName("Outro Nome");
        clientes.atualizar(cliente);
        clientes.excluir(cliente.getId());

        assertEquals(List.of("customer.created", "customer.updated", "customer.deleted"),
                eventos.stream().map(EventoCrud::tipoEvento).toList());
        assertTrue(eventos.stream().allMatch(e -> cliente.getId().equals(e.pgId())));
        assertEquals("Customer", eventos.get(0).entidade());
        assertEquals("doc-eventos", eventos.get(0).dados().get("document"));
        assertEquals("Outro Nome", eventos.get(1).dados().get("name"));
        assertTrue(eventos.get(2).dados().isEmpty());
    }

    @Test
    void contaReferenciaOClientePelaChaveEstrangeira() {
        Cliente cliente = clientes.criar(novoCliente("doc-conta"));
        eventos.clear();
        Conta conta = novaConta(cliente, "conta-fk");

        EventoCrud evento = eventos.get(0);
        assertEquals("account.created", evento.tipoEvento());
        assertEquals(conta.getId(), evento.pgId());
        assertEquals(cliente.getId(), evento.dados().get("customerPgId"));
        assertEquals("ATIVA", evento.dados().get("status"));
    }

    @Test
    void transacaoEUsoDeDispositivoPublicamOsEventosDoEsquema() {
        Cliente cliente = clientes.criar(novoCliente("doc-tx"));
        Conta origem = novaConta(cliente, "tx-origem");
        Conta destino = novaConta(cliente, "tx-destino");
        Dispositivo dispositivo = dispositivos.criar(novoDispositivo("fp-tx"));
        eventos.clear();

        Transacao transacao = new Transacao();
        transacao.setOrigem(origem);
        transacao.setDestino(destino);
        transacao.setDispositivo(dispositivo);
        transacao.setAmount(new BigDecimal("1500.00"));
        transacao.setChannel("app");
        transacoes.criar(transacao);

        UsoDispositivo uso = new UsoDispositivo();
        uso.setConta(origem);
        uso.setDispositivo(dispositivo);
        usos.criar(uso);
        usos.excluir(uso.getId());

        assertEquals(List.of("transaction.created", "account_device.linked", "account_device.unlinked"),
                eventos.stream().map(EventoCrud::tipoEvento).toList());
        Map<String, Object> dadosTransacao = eventos.get(0).dados();
        assertEquals(origem.getId(), dadosTransacao.get("originAccountPgId"));
        assertEquals(destino.getId(), dadosTransacao.get("destinationAccountPgId"));
        assertEquals(dispositivo.getId(), dadosTransacao.get("devicePgId"));
        assertEquals("1500.00", dadosTransacao.get("amount"));
        assertEquals(origem.getId(), eventos.get(2).dados().get("accountPgId"));
        assertEquals(dispositivo.getId(), eventos.get(2).dados().get("devicePgId"));
    }

    @Test
    void atualizarTransacaoNaoEhSuportadoENaoAlteraOBanco() {
        Cliente cliente = clientes.criar(novoCliente("doc-tx-update"));
        Conta origem = novaConta(cliente, "up-origem");
        Conta destino = novaConta(cliente, "up-destino");
        Transacao transacao = new Transacao();
        transacao.setOrigem(origem);
        transacao.setDestino(destino);
        transacao.setAmount(new BigDecimal("10.00"));
        transacao.setChannel("app");
        transacao = transacoes.criar(transacao);
        eventos.clear();

        transacao.setChannel("web");
        Transacao alterada = transacao;

        assertThrows(UnsupportedOperationException.class, () -> transacoes.atualizar(alterada));
        assertEquals("app", transacoes.buscarPorId(transacao.getId()).orElseThrow().getChannel());
        assertTrue(eventos.isEmpty());
    }

    @Test
    void excluirDispositivoNaoEhSuportadoENaoRemoveORegistro() {
        Dispositivo dispositivo = dispositivos.criar(novoDispositivo("fp-excluir"));
        eventos.clear();

        assertThrows(UnsupportedOperationException.class, () -> dispositivos.excluir(dispositivo.getId()));
        assertTrue(dispositivos.buscarPorId(dispositivo.getId()).isPresent());
        assertTrue(eventos.isEmpty());
    }

    @Test
    void cadaEventoTemIdentificadorUnicoEMomentoDaOperacao() {
        Instant antes = Instant.now();
        Cliente cliente = clientes.criar(novoCliente("doc-envelope"));
        cliente.setName("Novo");
        clientes.atualizar(cliente);

        assertEquals(2, eventos.size());
        assertNotNull(eventos.get(0).eventId());
        assertNotEquals(eventos.get(0).eventId(), eventos.get(1).eventId());
        assertFalse(eventos.get(0).occurredAt().isBefore(antes));
        assertFalse(eventos.get(1).occurredAt().isBefore(eventos.get(0).occurredAt()));
    }

    @Test
    void naoPublicaEventoQuandoATransacaoDeBancoFalha() {
        clientes.criar(novoCliente("doc-duplicado"));
        eventos.clear();

        assertThrows(RuntimeException.class, () -> clientes.criar(novoCliente("doc-duplicado")));
        assertTrue(eventos.isEmpty());
    }

    @Test
    void falhaNoPublicadorNaoDesfazOCrud() {
        RepositorioGenerico<Cliente, Long> comFalha = new RepositorioGenerico<>(fabrica, Cliente.class,
                ConversoresEvento.CLIENTE, evento -> {
                    throw new IllegalStateException("redis fora do ar");
                });

        Cliente criado = comFalha.criar(novoCliente("doc-redis-fora"));

        assertTrue(clientes.buscarPorId(criado.getId()).isPresent());
    }

    @Test
    void conversorSemEventosNaoPublicaNada() {
        RepositorioGenerico<Dispositivo, Long> semEventos = new RepositorioGenerico<>(fabrica, Dispositivo.class,
                ConversorEvento.semEventos(), eventos::add);

        semEventos.criar(novoDispositivo("fp-sem-eventos"));

        assertTrue(eventos.isEmpty());
    }

    private static Dispositivo novoDispositivo(String fingerprint) {
        Dispositivo dispositivo = new Dispositivo();
        dispositivo.setFingerprint(fingerprint);
        return dispositivo;
    }

    @Test
    void conversorSemEventosNaoDefineTipoNemDados() {
        ConversorEvento<Dispositivo> conversor = ConversorEvento.semEventos();

        for (Operacao operacao : Operacao.values()) {
            assertEquals(null, conversor.tipoEvento(operacao));
        }
        assertEquals(null, conversor.entidade());
        assertEquals(null, conversor.pgId(new Dispositivo()));
        assertTrue(conversor.dados(new Dispositivo(), Operacao.CRIADO).isEmpty());
    }
}
