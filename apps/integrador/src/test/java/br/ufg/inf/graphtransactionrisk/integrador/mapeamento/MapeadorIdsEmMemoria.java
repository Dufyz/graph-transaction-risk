package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link MapeadorIds} fake para testes: UUID determinístico por (entityType, pgId) e controle de
 * {@code last_occurred_at} em memória, com a mesma regra da implementação JDBC.
 */
public class MapeadorIdsEmMemoria implements MapeadorIds {

    private final Map<String, UUID> ids = new HashMap<>();
    private final Map<String, Instant> ultimos = new HashMap<>();
    public final List<String> criados = new ArrayList<>();

    /** UUID que o fake atribui a (entityType, pgId). */
    public static UUID uuid(String entityType, long pgId) {
        return UUID.nameUUIDFromBytes((entityType + ":" + pgId).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public synchronized UUID resolverOuCriar(String entityType, long pgId) {
        return ids.computeIfAbsent(chave(entityType, pgId), k -> {
            criados.add(k);
            return uuid(entityType, pgId);
        });
    }

    @Override
    public synchronized Optional<UUID> buscar(String entityType, long pgId) {
        return Optional.ofNullable(ids.get(chave(entityType, pgId)));
    }

    @Override
    public synchronized ResultadoAplicacao aplicarSeMaisRecente(String entityType, long pgId, Instant occurredAt,
                                                                Runnable escrita) {
        String chave = chave(entityType, pgId);
        Instant ultimo = ultimos.get(chave);
        if (!ids.containsKey(chave) || (ultimo != null && !ultimo.isBefore(occurredAt))) {
            return ResultadoAplicacao.OBSOLETO;
        }
        escrita.run(); // se falhar, last_occurred_at não muda (como o rollback do JDBC)
        ultimos.put(chave, occurredAt);
        return ResultadoAplicacao.APLICADO;
    }

    private static String chave(String entityType, long pgId) {
        return entityType + ":" + pgId;
    }
}
