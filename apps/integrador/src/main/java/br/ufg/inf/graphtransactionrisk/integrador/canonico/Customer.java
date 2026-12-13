package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.UUID;

/**
 * Cliente no modelo canônico (docs/modelo-canonico.md). Em remoções, só {@code id} vem preenchido.
 * {@code address} é nulo quando o evento não traz o endereço (eventos anteriores ao endereço,
 * remoções e {@code customer.updated} que não o alteram).
 *
 * @param id        UUID canônico
 * @param name      nome
 * @param document  documento (CPF/CNPJ)
 * @param createdAt criação do cadastro
 * @param address   endereço, ou {@code null} se o evento não o trouxe
 */
public record Customer(UUID id, String name, String document, Instant createdAt, Address address) {
}
