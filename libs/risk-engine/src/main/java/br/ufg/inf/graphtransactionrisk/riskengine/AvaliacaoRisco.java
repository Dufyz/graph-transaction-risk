package br.ufg.inf.graphtransactionrisk.riskengine;

import java.util.List;
import java.util.Objects;

/**
 * Resultado da avaliação de uma transação pelo {@link MotorRisco}.
 *
 * @param transacaoId ID da transação avaliada
 * @param score       soma dos pesos das regras que dispararam, de 0 a {@value MotorRisco#SCORE_MAXIMO}
 * @param decisao     decisão tomada a partir do score
 * @param regras      códigos das regras que dispararam, na ordem do motor; termina com
 *                    {@value MotorRisco#TEMPO_ESGOTADO} quando a avaliação ficou incompleta
 * @param completa    {@code false} se alguma regra não terminou no tempo limite ou falhou
 */
public record AvaliacaoRisco(
        String transacaoId,
        int score,
        Decisao decisao,
        List<String> regras,
        boolean completa) {

    /**
     * Valida os campos obrigatórios e guarda uma cópia imutável de {@code regras}.
     *
     * @throws NullPointerException se {@code transacaoId}, {@code decisao} ou {@code regras} for nulo
     */
    public AvaliacaoRisco {
        Objects.requireNonNull(transacaoId, "transacaoId");
        Objects.requireNonNull(decisao, "decisao");
        regras = List.copyOf(regras);
    }
}
