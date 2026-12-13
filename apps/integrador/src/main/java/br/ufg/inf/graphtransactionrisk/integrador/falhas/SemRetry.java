package br.ufg.inf.graphtransactionrisk.integrador.falhas;

/**
 * Marca exceções que não justificam o retry imediato da rota ({@link PoliticaRetry}): repetir em
 * milissegundos daria o mesmo erro. O evento vai direto para a dead-letter como {@code PENDENTE}
 * (não é um dado inválido), e o {@link Reprocessador} ainda o tenta nos próximos ciclos.
 */
public interface SemRetry {
}
