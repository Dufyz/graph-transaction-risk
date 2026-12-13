package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Account;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code account.created/updated/deleted} → nó {@code Account} + {@code OWNS} (docs/modelo-grafo.md,
 * 6.2). O titular vem de {@code customerPgId}; se o cliente ainda não chegou, vira nó "esboço".
 */
public final class TradutorAccount extends TradutorEntidade<Account> {

    static final Set<String> STATUS = Set.of("ATIVA", "BLOQUEADA", "ENCERRADA");

    static final String UPSERT = """
            MERGE (a:Account {id: $id})
            SET a.pgId = $pgId,
                a.number = $number,
                a.status = $status,
                a.openedAt = datetime($openedAt)
            WITH a
            OPTIONAL MATCH (oc:Customer)-[old:OWNS]->(a)
              WHERE oc.id <> $customerId
            DELETE old
            WITH DISTINCT a
            MERGE (c:Customer {id: $customerId})
            MERGE (c)-[:OWNS]->(a)""";

    /** Aceita {@code account.created}, {@code account.updated} e {@code account.deleted}. */
    public TradutorAccount() {
        super("Account", Set.of("account.created", "account.updated"), "account.deleted");
    }

    @Override
    Account montar(UUID id, Map<String, Object> dados, MapeadorIds ids) {
        String status = Dados.texto(dados, "status");
        if (!STATUS.contains(status)) {
            throw new DadoInvalidoException("status de conta inválido: " + status + " (esperado " + STATUS + ")");
        }
        UUID titular = ids.resolverOuCriar("Customer", Dados.id(dados, "customerPgId"));
        return new Account(id, titular, Dados.texto(dados, "number"), status, Dados.instante(dados, "openedAt"));
    }

    @Override
    Account soId(UUID id) {
        return new Account(id, null, null, null, null);
    }

    @Override
    UUID idDe(Account a) {
        return a.id();
    }

    @Override
    ComandoNeo4j gravar(Account a, long pgId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", a.id().toString());
        p.put("pgId", pgId);
        p.put("number", a.number());
        p.put("status", a.status());
        p.put("openedAt", a.openedAt().toString());
        p.put("customerId", a.customerId().toString());
        return new ComandoNeo4j(UPSERT, p);
    }
}
