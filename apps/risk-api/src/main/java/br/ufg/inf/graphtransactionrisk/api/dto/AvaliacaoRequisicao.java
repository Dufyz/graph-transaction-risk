package br.ufg.inf.graphtransactionrisk.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Corpo de {@code POST /transactions/evaluate}. {@code id} e {@code momento} são opcionais.
 *
 * @param id             UUID da transação já sincronizada no grafo; gerado se omitido
 * @param contaOrigemId  id da conta de origem
 * @param contaDestinoId id da conta de destino
 * @param valor          valor, maior que zero
 * @param moeda          moeda; padrão BRL
 * @param momento        momento da transação; padrão agora
 * @param canal          canal da transação
 * @param dispositivoId  id do dispositivo usado, se houver
 */
public record AvaliacaoRequisicao(
        @Schema(description = "UUID da transação já sincronizada no grafo; se omitido, a API gera um", example = "9b2f5c1e-6a3d-4e8b-a1c7-2d4f8e0b1a33")
        String id,
        @Schema(description = "Id da conta de origem", example = "85dc0350-37d4-3414-8e85-e3485e3b1cc1")
        @NotBlank String contaOrigemId,
        @Schema(description = "Id da conta de destino", example = "0ab04285-510f-39ed-8947-9739cbe03116")
        @NotBlank String contaDestinoId,
        @Schema(description = "Valor da transação, maior que zero", example = "9100.00")
        @NotNull @DecimalMin(value = "0.00", inclusive = false) BigDecimal valor,
        @Schema(description = "Moeda; padrão BRL", example = "BRL")
        String moeda,
        @Schema(description = "Momento da transação; padrão: agora")
        Instant momento,
        @Schema(description = "Canal da transação", example = "PIX")
        String canal,
        @Schema(description = "Id do dispositivo usado, se houver")
        String dispositivoId) {
}
