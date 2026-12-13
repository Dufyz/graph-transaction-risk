package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.Regra;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * {@code VALOR_ALTO}: o valor da transação é alto.
 *
 * <p>Dispara quando o valor é maior ou igual ao limite (padrão R$ 5.000,00). A comparação usa
 * {@link BigDecimal#compareTo}, então a escala não importa ({@code 5000} e {@code 5000.00} são iguais).
 * Não consulta o grafo.
 */
public class RegraValorAlto implements Regra {

    /** Código da regra. */
    public static final String CODIGO = "VALOR_ALTO";

    /** Peso somado ao score: 30. */
    public static final int PESO = 30;

    /** Limite padrão: R$ 5.000,00. */
    public static final BigDecimal LIMITE_PADRAO = new BigDecimal("5000.00");

    private final BigDecimal limite;

    /** Regra com o limite padrão de R$ 5.000,00. */
    public RegraValorAlto() {
        this(LIMITE_PADRAO);
    }

    /**
     * Regra com limite próprio.
     *
     * @param limite menor valor que faz a regra disparar
     */
    public RegraValorAlto(BigDecimal limite) {
        this.limite = Objects.requireNonNull(limite, "limite");
    }

    /** {@inheritDoc} */
    @Override
    public String codigo() {
        return CODIGO;
    }

    /** {@inheritDoc} */
    @Override
    public int peso() {
        return PESO;
    }

    /** {@inheritDoc} */
    @Override
    public boolean dispara(Transacao transacao) {
        return transacao.valor().compareTo(limite) >= 0;
    }
}
