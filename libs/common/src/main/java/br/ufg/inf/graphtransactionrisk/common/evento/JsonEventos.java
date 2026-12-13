package br.ufg.inf.graphtransactionrisk.common.evento;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.time.Instant;

/**
 * Serialização dos eventos em JSON (Gson), com datas em ISO-8601 UTC.
 *
 * <p>Ao ler, números inteiros de {@code payload.data} voltam como {@code Long} e decimais como
 * {@code Double}; acentos e caracteres como {@code <}, {@code >} e {@code &} não são escapados. O
 * comportamento com JSON inválido está em docs/testes-common.md, seção 4.
 */
public final class JsonEventos {

    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(Instant.class, new AdaptadorInstant().nullSafe())
            // números inteiros voltam como Long (e não Double) ao ler Map<String, Object>
            .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
            .disableHtmlEscaping()
            .create();

    private JsonEventos() {
    }

    /**
     * Converte o evento em JSON compacto.
     *
     * @param evento evento a serializar
     * @return o envelope em JSON, com {@code source} em minúsculas e datas em ISO-8601 UTC
     */
    public static String paraJson(CrudOperation evento) {
        return GSON.toJson(evento);
    }

    /**
     * Lê um evento de JSON. O envelope é validado pelo construtor de {@link CrudOperation}, mas a
     * {@code schemaVersion} não é conferida (ausente, vira 0).
     *
     * @param json texto do evento
     * @return o evento, ou {@code null} se {@code json} for nulo ou vazio
     * @throws com.google.gson.JsonSyntaxException se o JSON for malformado ou não for um objeto
     * @throws java.time.format.DateTimeParseException se {@code occurredAt} não for ISO-8601
     * @throws RuntimeException se faltar um campo obrigatório ou {@code source} for desconhecido
     *                          (com a {@link IllegalArgumentException} da validação como causa)
     */
    public static CrudOperation deJson(String json) {
        return GSON.fromJson(json, CrudOperation.class);
    }

    private static final class AdaptadorInstant extends TypeAdapter<Instant> {
        @Override
        public void write(JsonWriter out, Instant valor) throws IOException {
            out.value(valor.toString());
        }

        @Override
        public Instant read(JsonReader in) throws IOException {
            return Instant.parse(in.nextString());
        }
    }
}