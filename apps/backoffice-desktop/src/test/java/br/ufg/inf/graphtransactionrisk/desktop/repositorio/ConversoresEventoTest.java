package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Endereco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivo;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Dados dos eventos de {@code spd.pg.events}, sem banco: endereço aninhado e demais conversores inalterados. */
class ConversoresEventoTest {

    private static final Instant CRIADO = Instant.parse("2026-11-27T14:03:00Z");

    private static <T> T comId(T entidade, long id) {
        try {
            Field campo = entidade.getClass().getDeclaredField("id");
            campo.setAccessible(true);
            campo.set(entidade, id);
            return entidade;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cliente cliente() {
        Endereco endereco = new Endereco();
        endereco.setStreet("Rua 10");
        endereco.setNumber("250");
        endereco.setCity("Goiânia");
        endereco.setState("GO");
        endereco.setZipCode("74000-000");
        Cliente cliente = comId(new Cliente(), 7L);
        cliente.setName("Maria Souza");
        cliente.setDocument("123.456.789-00");
        cliente.setCreatedAt(CRIADO);
        cliente.setEndereco(endereco);
        return cliente;
    }

    @Test
    void cliente_criado_e_atualizado_levam_o_endereco_como_objeto_aninhado_com_texto() {
        for (Operacao operacao : List.of(Operacao.CRIADO, Operacao.ATUALIZADO)) {
            Map<String, Object> dados = ConversoresEvento.CLIENTE.dados(cliente(), operacao);

            assertEquals(List.of("name", "document", "createdAt", "address"), List.copyOf(dados.keySet()));
            assertEquals("2026-11-27T14:03:00Z", dados.get("createdAt"));
            Map<?, ?> endereco = assertInstanceOf(Map.class, dados.get("address"), "não pode virar a string {street=...}");
            assertEquals(Map.of("street", "Rua 10", "number", "250", "city", "Goiânia", "state", "GO",
                    "zipCode", "74000-000"), endereco);
            assertEquals(List.of("street", "number", "city", "state", "zipCode"),
                    endereco.keySet().stream().map(Object::toString).toList());
        }
    }

    @Test
    void endereco_vira_objeto_no_json_do_evento() {
        CrudOperation evento = CrudOperation.doDesktop("customer.created", "Customer", 7L,
                ConversoresEvento.CLIENTE.dados(cliente(), Operacao.CRIADO));

        String json = JsonEventos.paraJson(evento);

        assertTrue(json.contains("\"address\":{\"street\":\"Rua 10\",\"number\":\"250\",\"city\":\"Goiânia\","
                + "\"state\":\"GO\",\"zipCode\":\"74000-000\"}"), json);
        Map<?, ?> lido = (Map<?, ?>) JsonEventos.deJson(json).payload().data().get("address");
        assertEquals("74000-000", lido.get("zipCode"));
    }

    @Test
    void cliente_excluido_continua_sem_dados_e_cliente_sem_endereco_omite_o_campo() {
        assertTrue(ConversoresEvento.CLIENTE.dados(cliente(), Operacao.EXCLUIDO).isEmpty());
        assertEquals("customer.deleted", ConversoresEvento.CLIENTE.tipoEvento(Operacao.EXCLUIDO));
        assertEquals(7L, ConversoresEvento.CLIENTE.pgId(cliente()));

        Cliente semEndereco = cliente();
        semEndereco.setEndereco(null);
        assertFalse(ConversoresEvento.CLIENTE.dados(semEndereco, Operacao.CRIADO).containsKey("address"));
        assertNull(ConversoresEvento.endereco(null));
    }

    @Test
    void campos_aninhados_omitem_nulos_e_convertem_valores_para_texto() {
        Map<String, Object> aninhado = new LinkedHashMap<>();
        aninhado.put("numero", 10L);
        aninhado.put("vazio", null);

        Map<String, Object> dados = ConversoresEvento.campos("id", 5L, "objeto", aninhado, "nulo", null, "data", CRIADO);

        assertEquals(5L, dados.get("id"));
        assertEquals(Map.of("numero", "10"), dados.get("objeto"));
        assertFalse(dados.containsKey("nulo"));
        assertEquals("2026-11-27T14:03:00Z", dados.get("data"));
    }

    @Test
    void demais_conversores_nao_mudaram() {
        Cliente cliente = cliente();
        Conta conta = comId(new Conta(), 42L);
        conta.setCliente(cliente);
        conta.setNumber("0001-23456-7");
        conta.setOpenedAt(CRIADO);
        Map<String, Object> dadosConta = ConversoresEvento.CONTA.dados(conta, Operacao.CRIADO);
        assertEquals(List.of("customerPgId", "number", "status", "openedAt"), List.copyOf(dadosConta.keySet()));
        assertEquals(7L, dadosConta.get("customerPgId"));
        assertEquals("ATIVA", dadosConta.get("status"));

        Dispositivo dispositivo = comId(new Dispositivo(), 13L);
        dispositivo.setFingerprint("fp-abc");
        dispositivo.setFirstSeenAt(CRIADO);
        assertEquals(Map.of("fingerprint", "fp-abc", "firstSeenAt", "2026-11-27T14:03:00Z"),
                ConversoresEvento.DISPOSITIVO.dados(dispositivo, Operacao.CRIADO));

        Conta destino = comId(new Conta(), 57L);
        Transacao transacao = comId(new Transacao(), 1001L);
        transacao.setOrigem(conta);
        transacao.setDestino(destino);
        transacao.setAmount(new BigDecimal("5200.00"));
        transacao.setTimestamp(CRIADO);
        transacao.setChannel("app");
        assertEquals(Map.of("originAccountPgId", 42L, "destinationAccountPgId", 57L, "amount", "5200.00",
                "currency", "BRL", "timestamp", "2026-11-27T14:03:00Z", "channel", "app"),
                ConversoresEvento.TRANSACAO.dados(transacao, Operacao.CRIADO));

        UsoDispositivo uso = new UsoDispositivo();
        uso.setConta(conta);
        uso.setDispositivo(dispositivo);
        uso.setFirstSeen(CRIADO);
        uso.setLastSeen(CRIADO);
        Map<String, Object> dadosUso = ConversoresEvento.USO_DISPOSITIVO.dados(uso, Operacao.CRIADO);
        assertEquals("2026-11-27T14:03:00Z", dadosUso.get("firstSeen"));
        assertFalse(dadosUso.values().stream().anyMatch(Map.class::isInstance));
    }
}
