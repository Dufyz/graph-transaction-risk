package br.ufg.inf.graphtransactionrisk.riskengine;

import java.time.Instant;
import java.util.Optional;

/**
 * Consultas ao grafo de transações usadas pelas regras que dependem do histórico.
 *
 * <p>O motor não conhece o banco: a implementação com Cypher sobre o Neo4j fica na API (consultas
 * em {@code docs/modelo-grafo.md}, seção 7.4) e os testes usam uma implementação em
 * memória. As implementações podem ser chamadas por várias threads ao mesmo tempo, uma por regra.
 */
public interface ConsultasGrafo {

    /**
     * Conta as transações enviadas pela conta no intervalo {@code [desde, ate)}.
     *
     * @param contaId ID da conta de origem
     * @param desde   início do intervalo (inclusivo)
     * @param ate     fim do intervalo (exclusivo); como o motor passa o momento da transação
     *                avaliada, ela própria não é contada
     * @return quantidade de transações enviadas, {@code 0} se a conta não existir
     */
    long transacoesEnviadas(String contaId, Instant desde, Instant ate);

    /**
     * Momento em que a conta usou o dispositivo pela primeira vez.
     *
     * @param contaId       ID da conta
     * @param dispositivoId ID do dispositivo
     * @return o {@code firstSeen} do uso, ou vazio se a conta nunca usou o dispositivo
     */
    Optional<Instant> primeiroUsoDispositivo(String contaId, String dispositivoId);

    /**
     * Conta quantas contas, além da informada, usam o dispositivo.
     *
     * @param contaId       ID da conta, que não entra na contagem
     * @param dispositivoId ID do dispositivo
     * @return quantidade de outras contas distintas que usam o dispositivo
     */
    long outrasContasNoDispositivo(String contaId, String dispositivoId);

    /**
     * Verifica se existe um caminho de transferências de uma conta a outra, com todas as transações
     * a partir de {@code desde}.
     *
     * @param contaInicialId    conta onde o caminho começa
     * @param contaFinalId      conta onde o caminho termina
     * @param desde             momento mínimo das transações do caminho
     * @param minTransferencias quantidade mínima de transferências no caminho (pelo menos 1)
     * @param maxTransferencias quantidade máxima de transferências no caminho
     * @return {@code true} se houver ao menos um caminho dentro dos limites
     */
    boolean existeCaminho(String contaInicialId, String contaFinalId, Instant desde,
            int minTransferencias, int maxTransferencias);
}
