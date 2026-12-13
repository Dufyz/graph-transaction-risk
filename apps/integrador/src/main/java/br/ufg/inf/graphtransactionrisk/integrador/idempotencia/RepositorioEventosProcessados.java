package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;

import java.util.UUID;

/**
 * Eventos já tratados pelo integrador ({@code integracao.processed_event}, docs/mapeamento-ids.md).
 * Base do receptor idempotente: o {@code eventId} é consultado na entrada e registrado só depois
 * que a escrita no destino terminou sem erro.
 */
public interface RepositorioEventosProcessados {

    /**
     * Se o evento já foi tratado (registrado) antes.
     *
     * @param eventId {@code eventId} do envelope
     * @return {@code true} se ele já está registrado
     */
    boolean jaProcessado(UUID eventId);

    /**
     * Registra o evento como tratado.
     *
     * @param eventId {@code eventId} do envelope
     * @return {@code true} se inseriu; {@code false} se ele já estava registrado (sem erro)
     */
    boolean registrar(UUID eventId);
}
