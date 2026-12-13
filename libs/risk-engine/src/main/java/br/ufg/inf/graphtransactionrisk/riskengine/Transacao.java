package br.ufg.inf.graphtransactionrisk.riskengine;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Transação a ser avaliada pelo {@link MotorRisco}.
 *
 * @param id             ID da transação, devolvido em {@link AvaliacaoRisco#transacaoId()}
 * @param contaOrigemId  ID da conta que envia
 * @param contaDestinoId ID da conta que recebe
 * @param valor          valor da transferência
 * @param moeda          código ISO-4217 da moeda (opcional; as regras atuais não o usam)
 * @param momento        momento da transação; as janelas de tempo das regras são contadas a partir dele
 * @param canal          canal de origem, como {@code PIX} (opcional; as regras atuais não o usam)
 * @param dispositivoId  ID do dispositivo usado (opcional); sem ele, as regras de dispositivo não disparam
 */
public record Transacao(
        String id,
        String contaOrigemId,
        String contaDestinoId,
        BigDecimal valor,
        String moeda,
        Instant momento,
        String canal,
        String dispositivoId) {

    /**
     * Valida os campos obrigatórios.
     *
     * @throws NullPointerException se {@code id}, {@code contaOrigemId}, {@code contaDestinoId},
     *                              {@code valor} ou {@code momento} for nulo
     */
    public Transacao {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(contaOrigemId, "contaOrigemId");
        Objects.requireNonNull(contaDestinoId, "contaDestinoId");
        Objects.requireNonNull(valor, "valor");
        Objects.requireNonNull(momento, "momento");
    }
}
