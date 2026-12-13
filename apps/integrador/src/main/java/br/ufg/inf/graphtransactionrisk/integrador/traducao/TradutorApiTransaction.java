package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Transaction;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * {@code transaction.created} da API → linha de {@code transaction}. Só criação: não existe
 * {@code transaction.updated}. {@code deviceId} é opcional; {@code card_id} e {@code merchant_id}
 * ficam nulos (o modelo canônico não os tem). {@code transaction.decided} ({@code RiskDecision}) não
 * é deste tradutor: é do {@link TradutorApiRiskDecision}.
 */
public final class TradutorApiTransaction extends TradutorApiEntidade<Transaction> {

    /** Aceita só {@code transaction.created}. */
    public TradutorApiTransaction() {
        super("Transaction", "transaction.created", null, null);
    }

    @Override
    Transaction montar(UUID id, Map<String, Object> dados, boolean criacao) {
        String moeda = Dados.texto(dados, "currency");
        if (!moeda.matches("[A-Z]{3}")) {
            throw new DadoInvalidoException("currency deveria ter 3 letras maiúsculas (ISO-4217): " + moeda);
        }
        return new Transaction(id, Dados.uuid(dados, "originAccountId"), Dados.uuid(dados, "destinationAccountId"),
                Dados.decimal(dados, "amount"), moeda, Dados.instante(dados, "timestamp"),
                Dados.texto(dados, "channel"), Dados.uuidOpcional(dados, "deviceId"));
    }

    @Override
    Transaction soId(UUID id) {
        // nunca chamado: Transaction não tem evento de remoção
        return new Transaction(id, null, null, null, null, null, null, null);
    }

    @Override
    EscritaNegocio escrita(TraducaoApi<Transaction> t) {
        Transaction tx = t.entidade();
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("amount", tx.amount());
        campos.put("currency", tx.currency());
        campos.put("timestamp", tx.timestamp());
        campos.put("channel", tx.channel());
        Map<String, Referencia> chaves = new LinkedHashMap<>();
        chaves.put("origin_account_id", new Referencia("Account", tx.originAccountId()));
        chaves.put("destination_account_id", new Referencia("Account", tx.destinationAccountId()));
        if (tx.deviceId() != null) {
            chaves.put("device_id", new Referencia("Device", tx.deviceId()));
        }
        return new EscritaNegocio("Transaction", t.acao(), tx.id(), t.occurredAt(), campos, chaves, null);
    }
}
