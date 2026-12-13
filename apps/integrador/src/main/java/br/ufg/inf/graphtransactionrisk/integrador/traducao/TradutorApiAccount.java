package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Account;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** {@code account.created/updated/deleted} da API → linha de {@code account}; titular em {@code customerId}. */
public final class TradutorApiAccount extends TradutorApiEntidade<Account> {

    /** Aceita {@code account.created}, {@code account.updated} e {@code account.deleted}. */
    public TradutorApiAccount() {
        super("Account", "account.created", "account.updated", "account.deleted");
    }

    @Override
    Account montar(UUID id, Map<String, Object> dados, boolean criacao) {
        String status = Dados.texto(dados, "status");
        if (!TradutorAccount.STATUS.contains(status)) {
            throw new DadoInvalidoException("status de conta inválido: " + status
                    + " (esperado " + TradutorAccount.STATUS + ")");
        }
        return new Account(id, Dados.uuid(dados, "customerId"), Dados.texto(dados, "number"), status,
                Dados.instante(dados, "openedAt"));
    }

    @Override
    Account soId(UUID id) {
        return new Account(id, null, null, null, null);
    }

    @Override
    EscritaNegocio escrita(TraducaoApi<Account> t) {
        Account a = t.entidade();
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("number", a.number());
        campos.put("status", a.status());
        campos.put("opened_at", a.openedAt());
        return new EscritaNegocio("Account", t.acao(), a.id(), t.occurredAt(), campos,
                Map.of("customer_id", new Referencia("Customer", a.customerId())), null);
    }
}
