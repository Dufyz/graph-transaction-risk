package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import java.util.Locale;

/**
 * Perfis de transação gerados pelo simulador. Cada perfil foi pensado para exercitar uma regra do
 * catálogo (docs/regras-risco.md); o perfil {@link #NORMAL} não deve disparar nenhuma regra por si.
 */
public enum TipoTransacao {

    /** Contas normais, valor baixo, dispositivo próprio da conta de origem. */
    NORMAL,
    /** Como a normal, mas com valor acima do limite de {@code VALOR_ALTO}. */
    VALOR_ALTO,
    /** Transferência entre contas consecutivas de um anel de ciclo: dispara {@code CICLO}. */
    CICLO,
    /** Origem no grupo do dispositivo compartilhado, usando esse dispositivo. */
    DISPOSITIVO_COMPARTILHADO,
    /** Origem normal usando o dispositivo de outra conta, que ela nunca usou: {@code DISPOSITIVO_NOVO}. */
    DISPOSITIVO_NOVO;

    /**
     * Nome usado na linha de comando e no relatório (ex.: {@code valor_alto}).
     *
     * @return o nome em minúsculas
     */
    public String nome() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Perfil a partir do nome, sem diferenciar maiúsculas.
     *
     * @param nome nome do perfil (ex.: {@code valor_alto})
     * @return o perfil
     * @throws IllegalArgumentException se o nome não for de nenhum perfil
     */
    public static TipoTransacao deNome(String nome) {
        return valueOf(nome.strip().toUpperCase(Locale.ROOT));
    }
}
