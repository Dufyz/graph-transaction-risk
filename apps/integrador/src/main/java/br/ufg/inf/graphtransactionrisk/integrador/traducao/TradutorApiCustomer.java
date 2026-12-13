package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Address;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Customer;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * {@code customer.created/updated/deleted} da API → linhas de {@code customer} e {@code address}.
 * {@code address} é obrigatório em {@code customer.created} ({@code customer.address_id} é
 * {@code NOT NULL}); em {@code customer.updated} é opcional e, se ausente, o endereço não muda.
 */
public final class TradutorApiCustomer extends TradutorApiEntidade<Customer> {

    /** Aceita {@code customer.created}, {@code customer.updated} e {@code customer.deleted}. */
    public TradutorApiCustomer() {
        super("Customer", "customer.created", "customer.updated", "customer.deleted");
    }

    @Override
    Customer montar(UUID id, Map<String, Object> dados, boolean criacao) {
        Address endereco = Dados.enderecoOpcional(dados, "address");
        if (criacao && endereco == null) {
            throw new DadoInvalidoException("campo obrigatório ausente em payload.data: address (customer.created)");
        }
        return new Customer(id, Dados.texto(dados, "name"), Dados.texto(dados, "document"),
                Dados.instante(dados, "createdAt"), endereco);
    }

    @Override
    Customer soId(UUID id) {
        return new Customer(id, null, null, null, null);
    }

    @Override
    EscritaNegocio escrita(TraducaoApi<Customer> t) {
        Customer c = t.entidade();
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("name", c.name());
        campos.put("document", c.document());
        campos.put("created_at", c.createdAt());
        return new EscritaNegocio("Customer", t.acao(), c.id(), t.occurredAt(), campos, Map.of(),
                colunasEndereco(c.address()));
    }

    /** Colunas da tabela {@code address}; {@code null} se não há endereço. */
    static Map<String, Object> colunasEndereco(Address a) {
        if (a == null) {
            return null;
        }
        Map<String, Object> colunas = new LinkedHashMap<>();
        colunas.put("street", a.street());
        colunas.put("number", a.number());
        colunas.put("city", a.city());
        colunas.put("state", a.state());
        colunas.put("zip_code", a.zipCode());
        return colunas;
    }
}
