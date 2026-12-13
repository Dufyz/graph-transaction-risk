package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Endereco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivo;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Conversores das entidades do desktop para os eventos de {@code spd.pg.events}
 * (docs/esquema-eventos.md). Em {@code payload.data}, IDs vão como {@code Long} e os demais valores
 * como texto; o endereço do cliente vai como objeto aninhado {@code address}.
 */
public final class ConversoresEvento {

    public static final ConversorEvento<Cliente> CLIENTE = new Padrao<>(
            "Customer", "customer", true, true, Cliente::getId,
            c -> campos(
                    "name", c.getName(),
                    "document", c.getDocument(),
                    "createdAt", c.getCreatedAt(),
                    "address", endereco(c.getEndereco())));

    public static final ConversorEvento<Conta> CONTA = new Padrao<>(
            "Account", "account", true, true, Conta::getId,
            c -> campos(
                    "customerPgId", c.getCliente().getId(),
                    "number", c.getNumber(),
                    "status", c.getStatus(),
                    "openedAt", c.getOpenedAt()));

    public static final ConversorEvento<Dispositivo> DISPOSITIVO = new Padrao<>(
            "Device", "device", true, false, Dispositivo::getId,
            d -> campos(
                    "fingerprint", d.getFingerprint(),
                    "os", d.getOs(),
                    "firstSeenAt", d.getFirstSeenAt()));

    public static final ConversorEvento<Transacao> TRANSACAO = new Padrao<>(
            "Transaction", "transaction", false, false, Transacao::getId,
            t -> campos(
                    "originAccountPgId", t.getOrigem().getId(),
                    "destinationAccountPgId", t.getDestino().getId(),
                    "devicePgId", t.getDispositivo() == null ? null : t.getDispositivo().getId(),
                    "amount", t.getAmount().toPlainString(),
                    "currency", t.getCurrency(),
                    "timestamp", t.getTimestamp(),
                    "channel", t.getChannel()));

    public static final ConversorEvento<UsoDispositivo> USO_DISPOSITIVO = new ConversorEvento<>() {
        @Override
        public String entidade() {
            return "AccountDevice";
        }

        @Override
        public String tipoEvento(Operacao operacao) {
            return switch (operacao) {
                case CRIADO, ATUALIZADO -> "account_device.linked";
                case EXCLUIDO -> "account_device.unlinked";
            };
        }

        @Override
        public Object pgId(UsoDispositivo uso) {
            return null;
        }

        @Override
        public Map<String, Object> dados(UsoDispositivo uso, Operacao operacao) {
            return campos(
                    "accountPgId", uso.getId().getContaId(),
                    "devicePgId", uso.getId().getDispositivoId(),
                    "firstSeen", uso.getFirstSeen(),
                    "lastSeen", uso.getLastSeen());
        }
    };

    private ConversoresEvento() {
    }

    /** Objeto {@code address} do evento ({@code street}, {@code number}, {@code city}, {@code state}, {@code zipCode}). */
    static Map<String, Object> endereco(Endereco e) {
        if (e == null) {
            return null;
        }
        return campos(
                "street", e.getStreet(),
                "number", e.getNumber(),
                "city", e.getCity(),
                "state", e.getState(),
                "zipCode", e.getZipCode());
    }

    /**
     * Pares chave/valor → mapa de {@code payload.data}, sem os valores nulos. {@code Long} fica como
     * está, um {@code Map} vira objeto aninhado (com os valores em texto) e o resto vira texto.
     */
    static Map<String, Object> campos(Object... paresChaveValor) {
        Map<String, Object> mapa = new LinkedHashMap<>();
        for (int i = 0; i < paresChaveValor.length; i += 2) {
            Object valor = paresChaveValor[i + 1];
            if (valor != null) {
                mapa.put((String) paresChaveValor[i], converter(valor));
            }
        }
        return mapa;
    }

    private static Object converter(Object valor) {
        if (valor instanceof Long) {
            return valor;
        }
        if (valor instanceof Map<?, ?> objeto) {
            Map<String, Object> aninhado = new LinkedHashMap<>();
            objeto.forEach((chave, v) -> {
                if (v != null) {
                    aninhado.put(chave.toString(), v.toString());
                }
            });
            return aninhado;
        }
        return valor.toString();
    }

    private record Padrao<T>(String entidade, String prefixo, boolean publicaAtualizacao,
                             boolean publicaExclusao, Function<T, Long> idDe,
                             Function<T, Map<String, Object>> dadosDe) implements ConversorEvento<T> {

        @Override
        public String tipoEvento(Operacao operacao) {
            return switch (operacao) {
                case CRIADO -> prefixo + ".created";
                case ATUALIZADO -> publicaAtualizacao ? prefixo + ".updated" : naoSuportada(operacao);
                case EXCLUIDO -> publicaExclusao ? prefixo + ".deleted" : naoSuportada(operacao);
            };
        }

        private String naoSuportada(Operacao operacao) {
            throw new UnsupportedOperationException(
                    "A operação " + operacao + " não é suportada para " + entidade
                            + " porque não existe evento correspondente no esquema de eventos");
        }

        @Override
        public Object pgId(T entidade) {
            return idDe.apply(entidade);
        }

        @Override
        public Map<String, Object> dados(T entidade, Operacao operacao) {
            return operacao == Operacao.EXCLUIDO ? Map.of() : dadosDe.apply(entidade);
        }
    }
}
