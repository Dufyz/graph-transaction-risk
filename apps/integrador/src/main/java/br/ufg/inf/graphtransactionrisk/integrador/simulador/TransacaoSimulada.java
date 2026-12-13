package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Transação gerada pelo simulador: gravada no Neo4j antes da fase de medição e depois enviada para
 * {@code POST /transactions/evaluate}. Os IDs são os UUIDs canônicos do grafo.
 *
 * @param id            UUID da transação (aleatório)
 * @param tipo          perfil da transação
 * @param origemId      conta de origem
 * @param destinoId     conta de destino
 * @param dispositivoId UUID do dispositivo usado; nunca nulo nos perfis do simulador
 * @param valor         valor
 * @param canal         canal
 * @param momento       momento da transação
 */
public record TransacaoSimulada(UUID id, TipoTransacao tipo, UUID origemId, UUID destinoId, UUID dispositivoId,
                                BigDecimal valor, String canal, Instant momento) {
}
