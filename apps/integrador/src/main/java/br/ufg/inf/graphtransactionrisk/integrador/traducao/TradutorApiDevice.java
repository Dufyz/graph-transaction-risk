package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.integrador.canonico.Device;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** {@code device.created/updated/deleted} da API → linha de {@code device} ({@code os} opcional). */
public final class TradutorApiDevice extends TradutorApiEntidade<Device> {

    /** Aceita {@code device.created}, {@code device.updated} e {@code device.deleted}. */
    public TradutorApiDevice() {
        super("Device", "device.created", "device.updated", "device.deleted");
    }

    @Override
    Device montar(UUID id, Map<String, Object> dados, boolean criacao) {
        return new Device(id, Dados.texto(dados, "fingerprint"), Dados.textoOpcional(dados, "os"),
                Dados.instante(dados, "firstSeenAt"));
    }

    @Override
    Device soId(UUID id) {
        return new Device(id, null, null, null);
    }

    @Override
    EscritaNegocio escrita(TraducaoApi<Device> t) {
        Device d = t.entidade();
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("fingerprint", d.fingerprint());
        campos.put("os", d.os());
        campos.put("first_seen_at", d.firstSeenAt());
        return new EscritaNegocio("Device", t.acao(), d.id(), t.occurredAt(), campos, Map.of(), null);
    }
}
