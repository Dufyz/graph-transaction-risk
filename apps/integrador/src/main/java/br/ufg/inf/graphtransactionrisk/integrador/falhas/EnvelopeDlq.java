package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Mensagem publicada em {@code spd.dlq} quando um evento entra na dead-letter. O {@code evento} vai
 * como <em>string</em> (o JSON original, sem reinterpretar), porque pode ser justamente um JSON
 * malformado. Campos desconhecidos ficam {@code null} no JSON.
 *
 * @param dlqId      id da linha em {@code integracao.dead_letter}; {@code null} se a gravação falhou
 * @param canal      canal Redis de origem do evento
 * @param eventId    {@code eventId} do envelope, ou {@code null} se não deu para ler
 * @param eventType  {@code eventType}, ou {@code null}
 * @param entityType {@code entityType}, ou {@code null}
 * @param status     {@code PENDENTE} ou {@code INVALIDO}
 * @param erro       descrição da falha
 * @param tentativas tentativas feitas antes de desistir (1 + retentativas)
 * @param falhouEm   momento em que o evento foi para a DLQ
 * @param evento     o JSON original, como texto
 */
public record EnvelopeDlq(Long dlqId, String canal, UUID eventId, String eventType, String entityType,
                          StatusDeadLetter status, String erro, int tentativas, Instant falhouEm, String evento) {

    /**
     * Exige status e momento da falha.
     *
     * @throws NullPointerException se {@code status} ou {@code falhouEm} for nulo
     */
    public EnvelopeDlq {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(falhouEm, "falhouEm");
    }

    /**
     * JSON compacto, na ordem dos campos do record.
     *
     * @return o envelope publicado em {@code spd.dlq} (docs/tratamento-falhas.md, seção 4)
     */
    public String paraJson() {
        JsonObject json = new JsonObject();
        json.addProperty("dlqId", dlqId);
        json.addProperty("canal", canal);
        json.addProperty("eventId", eventId == null ? null : eventId.toString());
        json.addProperty("eventType", eventType);
        json.addProperty("entityType", entityType);
        json.addProperty("status", status.name());
        json.addProperty("erro", erro);
        json.addProperty("tentativas", tentativas);
        json.addProperty("falhouEm", falhouEm.toString());
        json.addProperty("evento", evento);
        return json.toString();
    }
}
