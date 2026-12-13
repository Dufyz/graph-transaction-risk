package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import static br.ufg.inf.graphtransactionrisk.integrador.traducao.Eventos.evento;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Address;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIdsEmMemoria;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Endereço no {@link TradutorCustomer} (desktop → Neo4j). */
class TradutorCustomerEnderecoTest {

    private final MapeadorIdsEmMemoria ids = new MapeadorIdsEmMemoria();
    private final TradutorCustomer tradutor = new TradutorCustomer();

    private static Map<String, Object> clienteComEndereco() {
        Map<String, Object> dados = new LinkedHashMap<>(Eventos.cliente());
        dados.put("address", EventosApi.endereco());
        return dados;
    }

    @Test
    void endereco_vira_propriedades_address_do_no() {
        Traducao<Customer> t = tradutor.paraCanonico(evento("customer.created", "Customer", 7L, clienteComEndereco()), ids);

        assertEquals(new Address("Rua 10", "250", "Goiânia", "GO", "74000-000"), t.entidade().address());
        List<ComandoNeo4j> comandos = tradutor.paraNeo4j(t);
        assertTrue(comandos.get(0).cypher().contains("c += $endereco"), comandos.get(0).cypher());
        assertEquals(Map.of("addressStreet", "Rua 10", "addressNumber", "250", "addressCity", "Goiânia",
                "addressState", "GO", "addressZipCode", "74000-000"), comandos.get(0).params().get("endereco"));
    }

    @Test
    void sem_endereco_o_mapa_vai_vazio_e_o_merge_mantem_o_endereco_existente() {
        Traducao<Customer> t = tradutor.paraCanonico(evento("customer.updated", "Customer", 7L, Eventos.cliente()), ids);

        assertNull(t.entidade().address());
        ComandoNeo4j comando = tradutor.paraNeo4j(t).get(0);
        assertEquals(Map.of(), comando.params().get("endereco"));
        // nenhuma atribuição de address… a null: o "+=" com mapa vazio não remove nada
        assertTrue(!comando.cypher().contains("addressStreet"), comando.cypher());
        assertTrue(comando.cypher().startsWith("MERGE (c:Customer {id: $id})"), "MERGE idempotente mantido");
    }

    @Test
    void endereco_incompleto_e_invalido() {
        Map<String, Object> dados = clienteComEndereco();
        Map<String, Object> endereco = new LinkedHashMap<>(EventosApi.endereco());
        endereco.put("city", "  ");
        dados.put("address", endereco);

        DadoInvalidoException erro = assertThrows(DadoInvalidoException.class,
                () -> tradutor.paraCanonico(evento("customer.created", "Customer", 7L, dados), ids));
        assertTrue(erro.getMessage().contains("address.city"), erro.getMessage());
    }

    @Test
    void propriedades_de_endereco_nulo_sao_mapa_vazio() {
        assertEquals(Map.of(), TradutorCustomer.propriedadesEndereco(null));
    }
}
