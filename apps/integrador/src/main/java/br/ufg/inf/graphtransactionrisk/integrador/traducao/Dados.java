package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.Address;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;

/**
 * Leitura validada dos campos de {@code payload.data} (docs/esquema-eventos.md): formato do desktop
 * (IDs {@code Long}) e da API (IDs UUID em texto). Os demais campos têm os mesmos nomes e formatos.
 */
final class Dados {

    private Dados() {
    }

    static void exigirDesktop(CrudOperation evento) {
        if (evento.source() != CrudOperation.Source.DESKTOP) {
            throw new DadoInvalidoException("source deveria ser desktop, veio " + evento.source());
        }
    }

    static void exigirApi(CrudOperation evento) {
        if (evento.source() != CrudOperation.Source.API) {
            throw new DadoInvalidoException("source deveria ser api, veio " + evento.source());
        }
    }

    /** {@code payload.canonicalId} dos eventos da API, como UUID. */
    static UUID canonicalIdDoPayload(CrudOperation evento) {
        String texto = evento.payload().canonicalId();
        if (texto == null || texto.isBlank()) {
            throw new DadoInvalidoException("payload.canonicalId ausente");
        }
        return converterUuid("payload.canonicalId", texto);
    }

    static long pgIdDoPayload(CrudOperation evento) {
        Long pgId = evento.payload().pgId();
        if (pgId == null || pgId <= 0) {
            throw new DadoInvalidoException("payload.pgId ausente ou inválido: " + pgId);
        }
        return pgId;
    }

    static String texto(Map<String, Object> dados, String campo) {
        String valor = textoOpcional(dados, campo);
        if (valor == null) {
            throw ausente(campo);
        }
        return valor;
    }

    static String textoOpcional(Map<String, Object> dados, String campo) {
        Object valor = dados.get(campo);
        if (valor == null) {
            return null;
        }
        String texto = valor.toString();
        return texto.isBlank() ? null : texto;
    }

    static Instant instante(Map<String, Object> dados, String campo) {
        Instant valor = instanteOpcional(dados, campo);
        if (valor == null) {
            throw ausente(campo);
        }
        return valor;
    }

    static Instant instanteOpcional(Map<String, Object> dados, String campo) {
        String texto = textoOpcional(dados, campo);
        if (texto == null) {
            return null;
        }
        try {
            return Instant.parse(texto);
        } catch (DateTimeParseException e) {
            throw new DadoInvalidoException("data/hora inválida em " + campo + ": " + texto, e);
        }
    }

    static long id(Map<String, Object> dados, String campo) {
        Long valor = idOpcional(dados, campo);
        if (valor == null) {
            throw ausente(campo);
        }
        return valor;
    }

    static Long idOpcional(Map<String, Object> dados, String campo) {
        Object valor = dados.get(campo);
        if (valor == null) {
            return null;
        }
        long id;
        if (valor instanceof Long || valor instanceof Integer || valor instanceof Short) {
            id = ((Number) valor).longValue();
        } else if (valor instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            id = n.longValue();
        } else {
            try {
                id = Long.parseLong(valor.toString().strip());
            } catch (NumberFormatException e) {
                throw new DadoInvalidoException("ID inválido em " + campo + ": " + valor, e);
            }
        }
        if (id <= 0) {
            throw new DadoInvalidoException("ID inválido em " + campo + ": " + valor);
        }
        return id;
    }

    static UUID uuid(Map<String, Object> dados, String campo) {
        UUID valor = uuidOpcional(dados, campo);
        if (valor == null) {
            throw ausente(campo);
        }
        return valor;
    }

    static UUID uuidOpcional(Map<String, Object> dados, String campo) {
        String texto = textoOpcional(dados, campo);
        return texto == null ? null : converterUuid(campo, texto);
    }

    private static UUID converterUuid(String campo, String texto) {
        try {
            return UUID.fromString(texto.strip());
        } catch (IllegalArgumentException e) {
            throw new DadoInvalidoException("UUID inválido em " + campo + ": " + texto, e);
        }
    }

    /**
     * O objeto {@code address} ({@code street}, {@code number}, {@code city}, {@code state},
     * {@code zipCode}, todos obrigatórios), ou {@code null} se o campo não veio.
     */
    static Address enderecoOpcional(Map<String, Object> dados, String campo) {
        Object valor = dados.get(campo);
        if (valor == null) {
            return null;
        }
        if (!(valor instanceof Map<?, ?> mapa)) {
            throw new DadoInvalidoException(campo + " deveria ser um objeto, veio: " + valor);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> endereco = (Map<String, Object>) mapa;
        return new Address(texto(endereco, campo, "street"), texto(endereco, campo, "number"),
                texto(endereco, campo, "city"), texto(endereco, campo, "state"), texto(endereco, campo, "zipCode"));
    }

    private static String texto(Map<String, Object> objeto, String pai, String campo) {
        String valor = textoOpcional(objeto, campo);
        if (valor == null) {
            throw ausente(pai + "." + campo);
        }
        return valor;
    }

    /**
     * Inteiro obrigatório: número sem parte fracionária (ex.: {@code 70} ou {@code 70.0}) ou texto
     * com um inteiro (ex.: {@code "70"}).
     */
    static int inteiro(Map<String, Object> dados, String campo) {
        Object valor = dados.get(campo);
        if (valor == null) {
            throw ausente(campo);
        }
        if (valor instanceof Integer || valor instanceof Short || valor instanceof Byte) {
            return ((Number) valor).intValue();
        }
        if (valor instanceof Number n) {
            double d = n.doubleValue();
            if (d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
                throw new DadoInvalidoException("inteiro inválido em " + campo + ": " + valor);
            }
            return (int) d;
        }
        try {
            return Integer.parseInt(valor.toString().strip());
        } catch (NumberFormatException e) {
            throw new DadoInvalidoException("inteiro inválido em " + campo + ": " + valor, e);
        }
    }

    static BigDecimal decimal(Map<String, Object> dados, String campo) {
        String texto = texto(dados, campo);
        try {
            return new BigDecimal(texto.strip());
        } catch (NumberFormatException e) {
            throw new DadoInvalidoException("valor decimal inválido em " + campo + ": " + texto, e);
        }
    }

    private static DadoInvalidoException ausente(String campo) {
        return new DadoInvalidoException("campo obrigatório ausente em payload.data: " + campo);
    }
}
