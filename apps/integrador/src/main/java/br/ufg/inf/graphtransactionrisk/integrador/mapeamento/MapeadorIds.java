package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Correspondência entre o ID do PostgreSQL ({@code pgId}) e o UUID canônico de cada entidade
 * (docs/mapeamento-ids.md). {@code entityType} é o nome canônico: {@code Customer}, {@code Account},
 * {@code Device} ou {@code Transaction}.
 */
public interface MapeadorIds {

    /**
     * Devolve o UUID da entidade, criando o mapeamento na primeira vez (regras 1 e 2). Chamadas
     * repetidas ou concorrentes devolvem sempre o mesmo UUID.
     *
     * @param entityType nome canônico da entidade
     * @param pgId       ID no PostgreSQL
     * @return o UUID canônico
     */
    UUID resolverOuCriar(String entityType, long pgId);

    /**
     * UUID já mapeado, sem criar nada.
     *
     * @param entityType nome canônico da entidade
     * @param pgId       ID no PostgreSQL
     * @return o UUID, ou vazio se a entidade ainda não foi mapeada
     */
    Optional<UUID> buscar(String entityType, long pgId);

    /**
     * Aplica a escrita no destino só se {@code occurredAt} for mais recente que o último evento
     * aplicado à entidade (regra 7, coluna {@code last_occurred_at}). A marcação e a escrita formam
     * uma unidade: se a escrita falhar, a marcação é desfeita e a exceção é propagada.
     *
     * @param entityType nome canônico da entidade
     * @param pgId       ID no PostgreSQL
     * @param occurredAt {@code occurredAt} do evento
     * @param escrita    escrita no destino, executada só se o evento for mais recente
     * @return {@link ResultadoAplicacao#OBSOLETO} quando o evento é mais antigo (ou igual) ao último
     *         aplicado ou a entidade não está mapeada; nesse caso a escrita não é executada
     */
    ResultadoAplicacao aplicarSeMaisRecente(String entityType, long pgId, Instant occurredAt, Runnable escrita);

    /** Resultado de {@link #aplicarSeMaisRecente}. */
    enum ResultadoAplicacao {
        /** A escrita foi executada (e {@code last_occurred_at} avançou, quando a entidade tem mapeamento). */
        APLICADO,
        /** O evento foi descartado: não é mais recente que o último aplicado (ou nada a aplicar). */
        OBSOLETO
    }
}
