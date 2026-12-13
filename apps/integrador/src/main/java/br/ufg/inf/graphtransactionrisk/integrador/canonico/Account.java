package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.UUID;

/**
 * Conta no modelo canônico (docs/modelo-canonico.md). {@code status} é {@code ATIVA},
 * {@code BLOQUEADA} ou {@code ENCERRADA}. Em remoções, só {@code id} vem preenchido.
 *
 * @param id         UUID canônico
 * @param customerId titular ({@code Customer.id})
 * @param number     número da conta
 * @param status     {@code ATIVA}, {@code BLOQUEADA} ou {@code ENCERRADA}
 * @param openedAt   abertura da conta
 */
public record Account(UUID id, UUID customerId, String number, String status, Instant openedAt) {
}
