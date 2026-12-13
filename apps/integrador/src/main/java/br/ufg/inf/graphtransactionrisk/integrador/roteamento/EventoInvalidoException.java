package br.ufg.inf.graphtransactionrisk.integrador.roteamento;

/**
 * Evento que não pode ser processado: JSON malformado ou vazio, envelope incompleto,
 * {@code schemaVersion} desconhecido, tipo de evento sem tradutor ou dados inválidos. A mensagem
 * traz o motivo e o início do JSON original (no máximo {@value #LIMITE} caracteres).
 */
public class EventoInvalidoException extends RuntimeException {

    static final int LIMITE = 200;

    /** Motivo sem o JSON, usado na descrição gravada na dead-letter. */
    private final String motivo;

    /**
     * Evento inválido sem exceção de origem.
     *
     * @param motivo por que o evento foi rejeitado
     * @param json   JSON original (pode ser {@code null}); só o início entra na mensagem
     */
    public EventoInvalidoException(String motivo, String json) {
        this(motivo, json, null);
    }

    /**
     * Evento inválido com a exceção que revelou o problema.
     *
     * @param motivo por que o evento foi rejeitado
     * @param json   JSON original (pode ser {@code null}); só o início entra na mensagem
     * @param causa  exceção original (por exemplo, a do Gson ou uma {@code DadoInvalidoException})
     */
    public EventoInvalidoException(String motivo, String json, Throwable causa) {
        super("Evento inválido: " + motivo + ". Início do JSON: " + inicio(json), causa);
        this.motivo = motivo;
    }

    /**
     * Só o motivo, sem o JSON.
     *
     * @return o motivo passado ao construtor
     */
    public String motivo() {
        return motivo;
    }

    static String inicio(String texto) {
        if (texto == null) {
            return "null";
        }
        return texto.length() <= LIMITE ? texto : texto.substring(0, LIMITE) + "...";
    }
}
