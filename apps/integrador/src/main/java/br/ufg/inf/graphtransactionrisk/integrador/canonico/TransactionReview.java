package br.ufg.inf.graphtransactionrisk.integrador.canonico;

import java.time.Instant;
import java.util.UUID;

public record TransactionReview(UUID transactionId, String decision, Instant reviewedAt) {
}
