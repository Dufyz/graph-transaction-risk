package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import java.util.Map;

/**
 * Converte uma entidade do desktop no evento publicado quando ela muda.
 *
 * @param <T> entidade convertida
 */
public interface ConversorEvento<T> {

    /**
     * Nome do tipo de entidade que vai no envelope.
     *
     * @return {@code entityType} do evento, por exemplo {@code Customer}
     */
    String entidade();

    /**
     * Tipo do evento publicado para a operação.
     *
     * @param operacao o que aconteceu com a entidade
     * @return {@code eventType} do evento, por exemplo {@code customer.created}
     * @throws UnsupportedOperationException se o esquema de eventos não prevê a operação para essa entidade
     */
    String tipoEvento(Operacao operacao);

    /**
     * ID da entidade no PostgreSQL.
     *
     * @param entidade entidade alterada
     * @return ID da entidade no PostgreSQL, ou {@code null} se ela não tem ID próprio
     */
    Object pgId(T entidade);

    /**
     * Campos que vão em {@code payload.data}.
     *
     * @param entidade entidade alterada
     * @param operacao o que aconteceu com a entidade
     * @return campos de {@code payload.data}; vazio quando a operação é exclusão
     */
    Map<String, Object> dados(T entidade, Operacao operacao);

    /**
     * Conversor que não publica nada, para entidades sem evento no esquema.
     *
     * @param <T> entidade convertida
     * @return conversor cujo {@code tipoEvento} é sempre nulo
     */
    static <T> ConversorEvento<T> semEventos() {
        return new ConversorEvento<>() {
            @Override
            public String entidade() {
                return null;
            }

            @Override
            public String tipoEvento(Operacao operacao) {
                return null;
            }

            @Override
            public Object pgId(T entidade) {
                return null;
            }

            @Override
            public Map<String, Object> dados(T entidade, Operacao operacao) {
                return Map.of();
            }
        };
    }
}
