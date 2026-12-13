package br.ufg.inf.graphtransactionrisk.api.dto;

import br.ufg.inf.graphtransactionrisk.api.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.riskengine.AvaliacaoRisco;
import java.util.List;

/**
 * Decisão, score e códigos das regras acionadas. {@code completa=false} indica tempo esgotado.
 *
 * @param transacaoId id da transação avaliada
 * @param score       score de 0 a 100
 * @param decisao     decisão de risco
 * @param regras      códigos das regras acionadas
 * @param completa    {@code false} se o tempo limite do motor estourou
 */
public record AvaliacaoResposta(
        String transacaoId,
        int score,
        Decisao decisao,
        List<String> regras,
        boolean completa) {

    /**
     * Converte o resultado do motor.
     *
     * @param avaliacao resultado do motor de risco
     * @return a resposta correspondente
     */
    public static AvaliacaoResposta de(AvaliacaoRisco avaliacao) {
        return new AvaliacaoResposta(avaliacao.transacaoId(), avaliacao.score(),
                Decisao.valueOf(avaliacao.decisao().name()), avaliacao.regras(), avaliacao.completa());
    }
}
