package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link RepositorioDeadLetter} fake para testes, com a mesma semântica do JDBC (ids crescentes,
 * pendentes em ordem de criação, linha inexistente vira {@link DeadLetterException}). Pode ser
 * configurado para falhar em todas as operações.
 */
public class RepositorioDeadLetterEmMemoria implements RepositorioDeadLetter {

    private final Map<Long, DeadLetter> linhas = new LinkedHashMap<>();
    private long proximoId = 1;
    private Instant agora = Instant.parse("2026-12-01T10:00:00Z");
    private RuntimeException falha;

    /** Faz todas as operações seguintes lançarem {@code falha} ({@code null} volta ao normal). */
    public synchronized void falharCom(RuntimeException falha) {
        this.falha = falha;
    }

    @Override
    public synchronized long registrar(DeadLetter.Nova nova) {
        verificar();
        Objects.requireNonNull(nova, "nova");
        long id = proximoId++;
        agora = agora.plusSeconds(1);
        linhas.put(id, new DeadLetter(id, nova.canal(), nova.eventId(), nova.eventType(), nova.entityType(),
                nova.status(), nova.erro(), nova.tentativas(), 0, agora, agora, nova.evento()));
        return id;
    }

    @Override
    public synchronized List<DeadLetter> pendentes(int limite) {
        verificar();
        return linhas.values().stream()
                .filter(d -> d.status() == StatusDeadLetter.PENDENTE)
                .sorted(Comparator.comparing(DeadLetter::criadoEm).thenComparingLong(DeadLetter::id))
                .limit(limite)
                .toList();
    }

    @Override
    public synchronized void marcarReprocessado(long id) {
        verificar();
        DeadLetter d = existente(id);
        linhas.put(id, new DeadLetter(id, d.canal(), d.eventId(), d.eventType(), d.entityType(),
                StatusDeadLetter.REPROCESSADO, d.erro(), d.tentativas(), d.reprocessos(), d.criadoEm(),
                agora, d.evento()));
    }

    @Override
    public synchronized void registrarFalhaReprocesso(long id, StatusDeadLetter status, String erro) {
        verificar();
        DeadLetter d = existente(id);
        linhas.put(id, new DeadLetter(id, d.canal(), d.eventId(), d.eventType(), d.entityType(), status, erro,
                d.tentativas(), d.reprocessos() + 1, d.criadoEm(), agora, d.evento()));
    }

    /** Cópia de todas as linhas, em ordem de id. */
    public synchronized List<DeadLetter> todas() {
        return new ArrayList<>(linhas.values());
    }

    public synchronized DeadLetter linha(long id) {
        return existente(id);
    }

    private DeadLetter existente(long id) {
        DeadLetter d = linhas.get(id);
        if (d == null) {
            throw new DeadLetterException("Dead letter " + id + " não encontrada");
        }
        return d;
    }

    private void verificar() {
        if (falha != null) {
            throw falha;
        }
    }
}
