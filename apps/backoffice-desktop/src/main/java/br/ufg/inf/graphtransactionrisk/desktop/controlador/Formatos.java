package br.ufg.inf.graphtransactionrisk.desktop.controlador;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;
import javafx.util.StringConverter;

/**
 * Formatação de datas e conversores de texto usados pelas telas.
 */
final class Formatos {

    private static final DateTimeFormatter DATA_HORA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault());

    private Formatos() {
    }

    static String dataHora(Instant instante) {
        return instante == null ? "" : DATA_HORA.format(instante);
    }

    static <T> StringConverter<T> conversor(Function<T, String> texto) {
        return new StringConverter<>() {
            @Override
            public String toString(T objeto) {
                return objeto == null ? "" : texto.apply(objeto);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }
}
