package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.AccountDevice;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * {@code account_device.linked/unlinked} da API → upsert ou remoção da linha de
 * {@code account_device}. Não tem ID próprio nem {@code canonicalId}: a chave vem em
 * {@code payload.data} ({@code accountId} + {@code deviceId}, UUID). {@code firstSeen} e
 * {@code lastSeen} são obrigatórios só no {@code linked}.
 */
public final class TradutorApiAccountDevice implements TradutorApi<AccountDevice> {

    static final String LINKED = TradutorAccountDevice.LINKED;
    static final String UNLINKED = TradutorAccountDevice.UNLINKED;

    @Override
    public String entityType() {
        return EscritaNegocio.ACCOUNT_DEVICE;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(LINKED, UNLINKED);
    }

    @Override
    public TraducaoApi<AccountDevice> paraCanonico(CrudOperation evento) {
        Dados.exigirApi(evento);
        if (!entityType().equals(evento.entityType()) || !eventTypes().contains(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor da API de AccountDevice");
        }
        Map<String, Object> dados = evento.payload().data();
        boolean vincular = LINKED.equals(evento.eventType());
        AccountDevice uso = new AccountDevice(Dados.uuid(dados, "accountId"), Dados.uuid(dados, "deviceId"),
                vincular ? Dados.instante(dados, "firstSeen") : Dados.instanteOpcional(dados, "firstSeen"),
                vincular ? Dados.instante(dados, "lastSeen") : Dados.instanteOpcional(dados, "lastSeen"));
        return new TraducaoApi<>(vincular ? Acao.INSERIR : Acao.EXCLUIR, entityType(), null, evento.occurredAt(), uso);
    }

    @Override
    public EscritaNegocio paraPostgres(TraducaoApi<AccountDevice> t) {
        AccountDevice uso = t.entidade();
        Map<String, Referencia> chaves = new LinkedHashMap<>();
        chaves.put("account_id", new Referencia("Account", uso.accountId()));
        chaves.put("device_id", new Referencia("Device", uso.deviceId()));
        Map<String, Object> campos = new LinkedHashMap<>();
        if (t.acao() == Acao.INSERIR) {
            campos.put("first_seen", uso.firstSeen());
            campos.put("last_seen", uso.lastSeen());
        }
        return new EscritaNegocio(entityType(), t.acao(), null, t.occurredAt(), campos, chaves, null);
    }
}
