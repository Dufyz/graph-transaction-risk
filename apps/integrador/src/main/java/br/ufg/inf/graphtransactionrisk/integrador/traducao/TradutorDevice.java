package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Device;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code device.created/updated/deleted} → nó {@code Device}.
 *
 * <p>Como na seção 6.4 de docs/modelo-grafo.md, o MERGE é pelo {@code id}: um
 * {@code account_device.linked} que chegue antes cria o dispositivo "esboço" só com o {@code id}, e
 * um MERGE por {@code fingerprint} não o encontraria e criaria um segundo nó com o mesmo {@code id},
 * violando a restrição {@code device_id}. O {@code fingerprint} mantém a restrição de unicidade; como
 * o desktop o declara único no PostgreSQL, um fingerprint corresponde a um único {@code pgId} e,
 * pelo mapeamento, a um único UUID.
 * O desktop hoje não publica {@code device.deleted}; ele é aceito para quando publicar.
 */
public final class TradutorDevice extends TradutorEntidade<Device> {

    static final String UPSERT = """
            MERGE (dv:Device {id: $id})
            SET dv.pgId = $pgId,
                dv.fingerprint = $fingerprint,
                dv.os = $os,
                dv.firstSeenAt = datetime($firstSeenAt)""";

    /** Aceita {@code device.created}, {@code device.updated} e {@code device.deleted}. */
    public TradutorDevice() {
        super("Device", Set.of("device.created", "device.updated"), "device.deleted");
    }

    @Override
    Device montar(UUID id, Map<String, Object> dados, MapeadorIds ids) {
        return new Device(id, Dados.texto(dados, "fingerprint"), Dados.textoOpcional(dados, "os"),
                Dados.instante(dados, "firstSeenAt"));
    }

    @Override
    Device soId(UUID id) {
        return new Device(id, null, null, null);
    }

    @Override
    UUID idDe(Device d) {
        return d.id();
    }

    @Override
    ComandoNeo4j gravar(Device d, long pgId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", d.id().toString());
        p.put("pgId", pgId);
        p.put("fingerprint", d.fingerprint());
        p.put("os", d.os());
        p.put("firstSeenAt", d.firstSeenAt().toString());
        return new ComandoNeo4j(UPSERT, p);
    }
}
