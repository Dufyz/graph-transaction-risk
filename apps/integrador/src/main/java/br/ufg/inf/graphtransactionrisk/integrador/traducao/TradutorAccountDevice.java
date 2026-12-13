package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.AccountDevice;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code account_device.linked/unlinked} → cria ou remove {@code USES_DEVICE}. Não tem ID próprio
 * nem linha em {@code id_mapping} (chave: conta + dispositivo), então a ordem desses eventos não é
 * controlada (limitação da regra 7 de docs/mapeamento-ids.md).
 *
 * <p>Conta e dispositivo que ainda não chegaram viram nós "esboço" (MERGE por {@code id}).
 * {@code firstSeen} só é gravado na criação do relacionamento, como na seção 6.4 do modelo-grafo.md.
 */
public final class TradutorAccountDevice implements Tradutor<AccountDevice> {

    static final String VINCULAR = """
            MERGE (a:Account {id: $accountId})
            MERGE (dv:Device {id: $deviceId})
            MERGE (a)-[u:USES_DEVICE]->(dv)
              ON CREATE SET u.firstSeen = datetime($firstSeen)
            SET u.lastSeen = datetime($lastSeen)""";

    static final String DESVINCULAR = """
            MATCH (:Account {id: $accountId})-[u:USES_DEVICE]->(:Device {id: $deviceId})
            DELETE u""";

    static final String LINKED = "account_device.linked";
    static final String UNLINKED = "account_device.unlinked";

    @Override
    public String entityType() {
        return "AccountDevice";
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(LINKED, UNLINKED);
    }

    @Override
    public Traducao<AccountDevice> paraCanonico(CrudOperation evento, MapeadorIds ids) {
        Dados.exigirDesktop(evento);
        if (!entityType().equals(evento.entityType()) || !eventTypes().contains(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor de AccountDevice");
        }
        Map<String, Object> dados = evento.payload().data();
        long contaPgId = Dados.id(dados, "accountPgId");
        long dispositivoPgId = Dados.id(dados, "devicePgId");
        boolean vincular = LINKED.equals(evento.eventType());
        AccountDevice uso = new AccountDevice(
                ids.resolverOuCriar("Account", contaPgId),
                ids.resolverOuCriar("Device", dispositivoPgId),
                vincular ? Dados.instante(dados, "firstSeen") : Dados.instanteOpcional(dados, "firstSeen"),
                vincular ? Dados.instante(dados, "lastSeen") : Dados.instanteOpcional(dados, "lastSeen"));
        return new Traducao<>(vincular ? Traducao.Acao.GRAVAR : Traducao.Acao.REMOVER, entityType(), null, uso);
    }

    @Override
    public List<ComandoNeo4j> paraNeo4j(Traducao<AccountDevice> traducao) {
        AccountDevice uso = traducao.entidade();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("accountId", uso.accountId().toString());
        p.put("deviceId", uso.deviceId().toString());
        if (traducao.acao() == Traducao.Acao.REMOVER) {
            return List.of(new ComandoNeo4j(DESVINCULAR, p));
        }
        p.put("firstSeen", uso.firstSeen().toString());
        p.put("lastSeen", uso.lastSeen().toString());
        return List.of(new ComandoNeo4j(VINCULAR, p));
    }
}
