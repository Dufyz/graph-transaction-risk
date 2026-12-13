package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.evento.JsonEventos;
import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.Processor;

/**
 * Converte o corpo (JSON bruto, como a escuta do Redis entregou) em {@link CrudOperation} e valida
 * o envelope. Em caso de sucesso o corpo passa a ser o {@code CrudOperation} e os headers
 * {@value #HEADER_EVENT_ID}, {@value #HEADER_ENTITY_TYPE} e {@value #HEADER_EVENT_TYPE} são
 * preenchidos; o JSON original fica na propriedade {@value #PROPRIEDADE_JSON}.
 *
 * <p>Qualquer problema vira {@link EventoInvalidoException}: corpo vazio, {@code "null"}, JSON
 * malformado, campo obrigatório ausente (o Gson lança RuntimeException), {@code occurredAt}
 * inválido, {@code source} desconhecido (vira null e cai na validação do envelope) e
 * {@code schemaVersion} diferente de {@value CrudOperation#SCHEMA_VERSION} (ausente vira 0).
 */
public class ValidadorEnvelope implements Processor {

    /** Header com o {@code eventId} do envelope, em texto. */
    public static final String HEADER_EVENT_ID = "eventId";
    /** Header com o {@code entityType}, usado pelo Message Router das rotas. */
    public static final String HEADER_ENTITY_TYPE = "entityType";
    /** Header com o {@code eventType}. */
    public static final String HEADER_EVENT_TYPE = "eventType";
    /** Propriedade da troca com o JSON exatamente como chegou, gravado na dead-letter em caso de falha. */
    public static final String PROPRIEDADE_JSON = "jsonOriginal";

    @Override
    public void process(Exchange troca) {
        Message mensagem = troca.getMessage();
        String json = mensagem.getBody(String.class);
        troca.setProperty(PROPRIEDADE_JSON, json);
        CrudOperation evento = converter(json);
        mensagem.setHeader(HEADER_EVENT_ID, evento.eventId().toString());
        mensagem.setHeader(HEADER_ENTITY_TYPE, evento.entityType());
        mensagem.setHeader(HEADER_EVENT_TYPE, evento.eventType());
        mensagem.setBody(evento);
    }

    /**
     * JSON → envelope validado.
     *
     * @param json corpo recebido do Redis
     * @return o envelope, com {@code schemaVersion} igual a {@value CrudOperation#SCHEMA_VERSION}
     * @throws EventoInvalidoException se o corpo estiver vazio, não for um envelope válido ou tiver
     *                                 outra {@code schemaVersion}
     */
    public static CrudOperation converter(String json) {
        if (json == null || json.isBlank()) {
            throw new EventoInvalidoException("corpo vazio", json);
        }
        CrudOperation evento;
        try {
            evento = JsonEventos.deJson(json);
        } catch (RuntimeException e) {
            throw new EventoInvalidoException("JSON malformado ou envelope incompleto (" + causaRaiz(e) + ")", json, e);
        }
        if (evento == null) {
            throw new EventoInvalidoException("JSON sem objeto (null)", json);
        }
        if (evento.schemaVersion() != CrudOperation.SCHEMA_VERSION) {
            throw new EventoInvalidoException("schemaVersion " + evento.schemaVersion()
                    + " não suportado (esperado " + CrudOperation.SCHEMA_VERSION + ")", json);
        }
        return evento;
    }

    /** Tamanho máximo da mensagem da causa: a do Gson repete o caminho JSON, que pode ser o corpo todo. */
    static final int LIMITE_CAUSA = 120;

    static String causaRaiz(Throwable e) {
        Throwable raiz = e;
        while (raiz.getCause() != null && raiz.getCause() != raiz) {
            raiz = raiz.getCause();
        }
        String mensagem = String.valueOf(raiz.getMessage()).replaceAll("\\s+", " ");
        if (mensagem.length() > LIMITE_CAUSA) {
            mensagem = mensagem.substring(0, LIMITE_CAUSA) + "...";
        }
        return raiz.getClass().getSimpleName() + ": " + mensagem;
    }
}
