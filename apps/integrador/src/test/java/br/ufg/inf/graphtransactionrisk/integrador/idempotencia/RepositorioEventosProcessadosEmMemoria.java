package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** {@link RepositorioEventosProcessados} fake para testes, com a mesma semântica do JDBC. */
public class RepositorioEventosProcessadosEmMemoria implements RepositorioEventosProcessados {

    private final Set<UUID> registrados = new LinkedHashSet<>();

    @Override
    public synchronized boolean jaProcessado(UUID eventId) {
        return registrados.contains(Objects.requireNonNull(eventId, "eventId"));
    }

    @Override
    public synchronized boolean registrar(UUID eventId) {
        return registrados.add(Objects.requireNonNull(eventId, "eventId"));
    }

    /** Cópia dos eventIds registrados. */
    public synchronized Set<UUID> registrados() {
        return Set.copyOf(registrados);
    }
}
