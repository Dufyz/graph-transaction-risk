package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Transaction;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code transaction.created} → nó {@code Transaction} + {@code SENT} + {@code RECEIVED_BY}
 * (docs/modelo-grafo.md, 6.3). Contas que ainda não chegaram viram nós "esboço".
 *
 * <p>{@code devicePgId} (opcional) é convertido em {@code deviceId} no objeto canônico, mas não é
 * gravado no grafo: o modelo-grafo.md ainda não define o vínculo Transaction→Device.
 */
public final class TradutorTransaction extends TradutorEntidade<Transaction> {

    static final String UPSERT = """
            MERGE (t:Transaction {id: $id})
            SET t.pgId = $pgId,
                t.amount = toFloat($amount),
                t.currency = $currency,
                t.timestamp = datetime($timestamp),
                t.channel = $channel
            WITH t
            MERGE (o:Account {id: $originId})
            MERGE (d:Account {id: $destId})
            MERGE (o)-[:SENT]->(t)
            MERGE (t)-[:RECEIVED_BY]->(d)""";

    /** Aceita só {@code transaction.created}. */
    public TradutorTransaction() {
        // o desktop só publica transaction.created; transaction.decided (API) não é desta rota
        super("Transaction", Set.of("transaction.created"), null);
    }

    @Override
    Transaction montar(UUID id, Map<String, Object> dados, MapeadorIds ids) {
        String moeda = Dados.texto(dados, "currency");
        if (!moeda.matches("[A-Z]{3}")) {
            throw new DadoInvalidoException("currency deveria ter 3 letras maiúsculas (ISO-4217): " + moeda);
        }
        Long devicePgId = Dados.idOpcional(dados, "devicePgId");
        return new Transaction(id,
                ids.resolverOuCriar("Account", Dados.id(dados, "originAccountPgId")),
                ids.resolverOuCriar("Account", Dados.id(dados, "destinationAccountPgId")),
                Dados.decimal(dados, "amount"),
                moeda,
                Dados.instante(dados, "timestamp"),
                Dados.texto(dados, "channel"),
                devicePgId == null ? null : ids.resolverOuCriar("Device", devicePgId));
    }

    @Override
    Transaction soId(UUID id) {
        // nunca chamado: Transaction não tem evento de remoção
        return new Transaction(id, null, null, null, null, null, null, null);
    }

    @Override
    UUID idDe(Transaction t) {
        return t.id();
    }

    @Override
    ComandoNeo4j gravar(Transaction t, long pgId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", t.id().toString());
        p.put("pgId", pgId);
        p.put("amount", t.amount().toPlainString());
        p.put("currency", t.currency());
        p.put("timestamp", t.timestamp().toString());
        p.put("channel", t.channel());
        p.put("originId", t.originAccountId().toString());
        p.put("destId", t.destinationAccountId().toString());
        return new ComandoNeo4j(UPSERT, p);
    }
}
