package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import br.ufg.inf.graphtransactionrisk.integrador.entrada.EscutaRedis;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.EventoInvalidoException;
import br.ufg.inf.graphtransactionrisk.integrador.roteamento.ValidadorEnvelope;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.apache.camel.Exchange;
import org.apache.camel.Message;
import org.apache.camel.Processor;

/**
 * Último passo da {@code onException} das rotas: grava o evento que falhou em
 * {@code integracao.dead_letter} ({@link RepositorioDeadLetter}) e publica o {@link EnvelopeDlq}
 * em {@code spd.dlq} ({@link PublicadorDlq}).
 *
 * <ul>
 *   <li>Status: {@link StatusDeadLetter#INVALIDO} se a causa for {@link EventoInvalidoException} ou
 *       {@link DadoInvalidoException} (sem retry); {@link StatusDeadLetter#PENDENTE} nos demais casos
 *       (falha transitória, depois de esgotado o retry).</li>
 *   <li>O JSON gravado é o original (propriedade {@value ValidadorEnvelope#PROPRIEDADE_JSON}, ou o
 *       corpo se a validação nem começou). {@code eventId}, {@code eventType} e {@code entityType}
 *       vêm dos headers do {@link ValidadorEnvelope} ou, se ele falhou, de uma leitura tolerante do
 *       JSON; o que não der para ler fica nulo (JSON malformado é gravado mesmo assim).</li>
 *   <li>Reprocesso: se a troca traz o header {@value #HEADER_DLQ_ID}, ela veio do
 *       {@link Reprocessador}, que atualiza a linha existente. Nada é gravado nem publicado aqui,
 *       para não criar uma segunda linha para o mesmo evento.</li>
 *   <li>Nunca lança: falha ao gravar ou ao publicar é registrada (ERROR, com o eventId e o início
 *       do JSON) e o processamento segue. A rota e a escuta não caem por causa da DLQ.</li>
 * </ul>
 */
public final class EncaminhadorDlq implements Processor {

    /** Header com o id da dead letter que está sendo reprocessada. */
    public static final String HEADER_DLQ_ID = "dlqId";

    /**
     * Propriedade com o número de retentativas já feitas. O Camel apaga os headers de redelivery
     * quando as tentativas se esgotam, então a rota a preenche a cada retentativa
     * ({@link #anotarRetentativa(Exchange)} no {@code onRedelivery}).
     */
    public static final String PROPRIEDADE_RETENTATIVAS = "retentativasDlq";

    /** Canal gravado quando a troca não traz o header do canal (não acontece com a EscutaRedis). */
    static final String CANAL_DESCONHECIDO = "desconhecido";

    /** Tamanho máximo da descrição do erro guardada e publicada. */
    static final int LIMITE_ERRO = 1_000;

    static final int LIMITE_LOG = 200;

    private static final System.Logger LOG = System.getLogger(EncaminhadorDlq.class.getName());

    private final RepositorioDeadLetter repositorio;
    private final PublicadorDlq publicador;
    private final Clock relogio;

    /**
     * Encaminhador com o relógio do sistema (UTC) para o {@code falhouEm} do envelope.
     *
     * @param repositorio onde gravar a dead letter
     * @param publicador  quem publica o envelope em {@code spd.dlq}
     */
    public EncaminhadorDlq(RepositorioDeadLetter repositorio, PublicadorDlq publicador) {
        this(repositorio, publicador, Clock.systemUTC());
    }

    EncaminhadorDlq(RepositorioDeadLetter repositorio, PublicadorDlq publicador, Clock relogio) {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio");
        this.publicador = Objects.requireNonNull(publicador, "publicador");
        this.relogio = Objects.requireNonNull(relogio, "relogio");
    }

    @Override
    public void process(Exchange troca) {
        try {
            encaminhar(troca);
        } catch (RuntimeException e) {
            // defesa final: a DLQ nunca derruba a rota
            LOG.log(System.Logger.Level.ERROR, "Falha inesperada ao encaminhar evento para a DLQ: " + e, e);
        }
    }

    private void encaminhar(Exchange troca) {
        Message msg = troca.getMessage();
        Throwable erro = troca.getProperty(Exchange.EXCEPTION_CAUGHT, Throwable.class);
        Object dlqId = msg.getHeader(HEADER_DLQ_ID);
        if (dlqId != null) {
            // nada é gravado nem publicado; o Reprocessador registra o resultado
            LOG.log(System.Logger.Level.DEBUG, "Reenvio da dead letter {0} falhou; a linha é atualizada pelo reprocessador",
                    dlqId);
            return;
        }

        String json = jsonOriginal(troca);
        Identificacao ident = identificar(msg, json);
        String canal = Objects.toString(msg.getHeader(EscutaRedis.HEADER_CANAL), CANAL_DESCONHECIDO);
        StatusDeadLetter status = invalido(erro) ? StatusDeadLetter.INVALIDO : StatusDeadLetter.PENDENTE;
        int tentativas = status == StatusDeadLetter.INVALIDO ? 1 : 1 + retentativas(troca);
        String motivo = descrever(erro);

        Long id = null;
        try {
            id = repositorio.registrar(new DeadLetter.Nova(canal, ident.eventId(), ident.eventType(),
                    ident.entityType(), status, motivo, tentativas, json));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha ao gravar a dead letter (eventId={0}, canal={1}): {2}. Início do JSON: {3}",
                    rotulo(ident.eventId()), canal, e, inicio(json));
        }

        EnvelopeDlq envelope = new EnvelopeDlq(id, canal, ident.eventId(), ident.eventType(), ident.entityType(),
                status, motivo, tentativas, relogio.instant(), json);
        boolean publicado = false;
        try {
            publicador.publicar(envelope.paraJson());
            publicado = true;
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha ao publicar em spd.dlq (eventId={0}, dlqId={1}): {2}. Início do JSON: {3}",
                    rotulo(ident.eventId()), id, e, inicio(json));
        }

        String porque = status == StatusDeadLetter.INVALIDO
                ? "é inválido (sem retry)" : "esgotou as " + tentativas + " tentativa(s)";
        LOG.log(System.Logger.Level.WARNING, "Evento {0} ({1}) do canal {2} {3}; {4} como {5} (dlqId={6}): {7}",
                rotulo(ident.eventId()), ident.eventType(), canal, porque, destino(id != null, publicado), status, id,
                motivo);
    }

    /** O que de fato aconteceu com a dead letter, para o log. */
    static String destino(boolean gravado, boolean publicado) {
        if (gravado && publicado) {
            return "gravado e publicado na DLQ";
        }
        if (gravado) {
            return "gravado na DLQ, mas a publicação em spd.dlq falhou";
        }
        if (publicado) {
            return "publicado em spd.dlq, mas a gravação na DLQ falhou";
        }
        return "nem gravado nem publicado na DLQ";
    }

    /**
     * Se a falha é de dado (não adianta tentar de novo): {@link EventoInvalidoException} ou {@link DadoInvalidoException}.
     *
     * @param erro exceção capturada (pode ser {@code null}); a cadeia de causas é percorrida
     * @return {@code true} se alguma exceção da cadeia for de dado inválido
     */
    public static boolean invalido(Throwable erro) {
        for (Throwable t = erro; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof EventoInvalidoException || t instanceof DadoInvalidoException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Classe e mensagem do erro, sem o JSON (que já é guardado à parte), com no máximo {@value #LIMITE_ERRO} caracteres.
     *
     * @param erro exceção capturada, ou {@code null}
     * @return a descrição, ou {@code "erro desconhecido"} se {@code erro} for nulo
     */
    public static String descrever(Throwable erro) {
        if (erro == null) {
            return "erro desconhecido";
        }
        String mensagem = erro instanceof EventoInvalidoException invalido ? invalido.motivo() : erro.getMessage();
        String texto = erro.getClass().getSimpleName() + ": " + mensagem;
        return texto.length() <= LIMITE_ERRO ? texto : texto.substring(0, LIMITE_ERRO) + "...";
    }

    static String jsonOriginal(Exchange troca) {
        String json = troca.getProperty(ValidadorEnvelope.PROPRIEDADE_JSON, String.class);
        if (json == null && troca.getMessage().getBody() instanceof String corpo) {
            json = corpo;
        }
        return json == null ? "" : json;
    }

    /**
     * Para o {@code onRedelivery}: guarda o contador de retentativas do Camel na troca.
     *
     * @param troca troca que está sendo reenviada
     */
    public static void anotarRetentativa(Exchange troca) {
        Integer contador = troca.getMessage().getHeader(Exchange.REDELIVERY_COUNTER, Integer.class);
        if (contador != null) {
            troca.setProperty(PROPRIEDADE_RETENTATIVAS, contador);
        }
    }

    /** Retentativas feitas pelo error handler do Camel (0 se não houve). */
    private static int retentativas(Exchange troca) {
        Integer contador = troca.getProperty(PROPRIEDADE_RETENTATIVAS, Integer.class);
        return contador == null ? 0 : contador;
    }

    record Identificacao(UUID eventId, String eventType, String entityType) {
    }

    /** Dos headers do {@link ValidadorEnvelope}; se faltarem, uma leitura tolerante do JSON. */
    static Identificacao identificar(Message msg, String json) {
        String eventId = msg.getHeader(ValidadorEnvelope.HEADER_EVENT_ID, String.class);
        String eventType = msg.getHeader(ValidadorEnvelope.HEADER_EVENT_TYPE, String.class);
        String entityType = msg.getHeader(ValidadorEnvelope.HEADER_ENTITY_TYPE, String.class);
        if (eventId == null || eventType == null || entityType == null) {
            JsonObject objeto = objeto(json);
            if (objeto != null) {
                eventId = eventId != null ? eventId : texto(objeto, "eventId");
                eventType = eventType != null ? eventType : texto(objeto, "eventType");
                entityType = entityType != null ? entityType : texto(objeto, "entityType");
            }
        }
        return new Identificacao(uuid(eventId), eventType, entityType);
    }

    private static JsonObject objeto(String json) {
        try {
            JsonElement elemento = JsonParser.parseString(json);
            return elemento.isJsonObject() ? elemento.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null; // JSON malformado: fica sem identificação
        }
    }

    private static String texto(JsonObject objeto, String campo) {
        JsonElement valor = objeto.get(campo);
        return valor != null && valor.isJsonPrimitive() ? valor.getAsString() : null;
    }

    private static UUID uuid(String valor) {
        if (valor == null) {
            return null;
        }
        try {
            return UUID.fromString(valor);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String rotulo(UUID eventId) {
        return eventId == null ? "desconhecido" : eventId.toString();
    }

    static String inicio(String texto) {
        return texto.length() <= LIMITE_LOG ? texto : texto.substring(0, LIMITE_LOG) + "...";
    }
}
