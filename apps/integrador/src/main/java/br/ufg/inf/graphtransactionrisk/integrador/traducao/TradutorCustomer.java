package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Address;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code customer.created/updated/deleted} → nó {@code Customer} (docs/modelo-grafo.md, 6.1).
 *
 * <p>O endereço ({@code payload.data.address}, opcional) vira as propriedades {@code addressStreet},
 * {@code addressNumber}, {@code addressCity}, {@code addressState} e {@code addressZipCode} do nó (o
 * Neo4j não guarda mapas). Ele é aplicado com {@code SET c += $endereco}: se o evento não traz o
 * endereço, o mapa vai vazio e as propriedades de endereço que o nó já tenha são mantidas.
 */
public final class TradutorCustomer extends TradutorEntidade<Customer> {

    static final String UPSERT = """
            MERGE (c:Customer {id: $id})
            SET c.pgId = $pgId,
                c.name = $name,
                c.document = $document,
                c.createdAt = datetime($createdAt),
                c += $endereco""";

    /** Aceita {@code customer.created}, {@code customer.updated} e {@code customer.deleted}. */
    public TradutorCustomer() {
        super("Customer", Set.of("customer.created", "customer.updated"), "customer.deleted");
    }

    @Override
    Customer montar(UUID id, Map<String, Object> dados, MapeadorIds ids) {
        return new Customer(id, Dados.texto(dados, "name"), Dados.texto(dados, "document"),
                Dados.instante(dados, "createdAt"), Dados.enderecoOpcional(dados, "address"));
    }

    @Override
    Customer soId(UUID id) {
        return new Customer(id, null, null, null, null);
    }

    @Override
    UUID idDe(Customer c) {
        return c.id();
    }

    @Override
    ComandoNeo4j gravar(Customer c, long pgId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", c.id().toString());
        p.put("pgId", pgId);
        p.put("name", c.name());
        p.put("document", c.document());
        p.put("createdAt", c.createdAt().toString());
        p.put("endereco", propriedadesEndereco(c.address()));
        return new ComandoNeo4j(UPSERT, p);
    }

    /** Propriedades {@code address…} do nó; mapa vazio (nada muda no nó) se o endereço é nulo. */
    static Map<String, Object> propriedadesEndereco(Address a) {
        Map<String, Object> p = new LinkedHashMap<>();
        if (a != null) {
            p.put("addressStreet", a.street());
            p.put("addressNumber", a.number());
            p.put("addressCity", a.city());
            p.put("addressState", a.state());
            p.put("addressZipCode", a.zipCode());
        }
        return p;
    }
}
