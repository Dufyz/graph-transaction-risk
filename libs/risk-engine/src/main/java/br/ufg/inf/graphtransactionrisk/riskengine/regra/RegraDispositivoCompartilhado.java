package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import br.ufg.inf.graphtransactionrisk.riskengine.Regra;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;

import java.util.Objects;

/**
 * {@code DISPOSITIVO_COMPARTILHADO}: o dispositivo da transação também é usado por outras contas.
 *
 * <p>Dispara quando o dispositivo é usado por pelo menos {@code minimoOutrasContas} contas além da
 * conta de origem (padrão 2), um padrão comum em redes de contas-laranja. Sem dispositivo na
 * transação, não dispara.
 */
public class RegraDispositivoCompartilhado implements Regra {

    /** Código da regra. */
    public static final String CODIGO = "DISPOSITIVO_COMPARTILHADO";

    /** Peso somado ao score: 25. */
    public static final int PESO = 25;

    /** Quantidade padrão de outras contas no mesmo dispositivo a partir da qual a regra dispara. */
    public static final long MINIMO_OUTRAS_CONTAS_PADRAO = 2;

    private final ConsultasGrafo consultas;
    private final long minimoOutrasContas;

    /**
     * Regra com o mínimo padrão de 2 outras contas.
     *
     * @param consultas acesso ao grafo
     */
    public RegraDispositivoCompartilhado(ConsultasGrafo consultas) {
        this(consultas, MINIMO_OUTRAS_CONTAS_PADRAO);
    }

    /**
     * Regra com mínimo próprio.
     *
     * @param consultas          acesso ao grafo
     * @param minimoOutrasContas quantidade de outras contas a partir da qual a regra dispara
     */
    public RegraDispositivoCompartilhado(ConsultasGrafo consultas, long minimoOutrasContas) {
        this.consultas = Objects.requireNonNull(consultas, "consultas");
        this.minimoOutrasContas = minimoOutrasContas;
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

    /**
     * {@inheritDoc}
     *
     * <p>Consulta {@link ConsultasGrafo#outrasContasNoDispositivo}.
     */
    @Override
    public boolean dispara(Transacao transacao) {
        if (transacao.dispositivoId() == null) {
            return false;
        }
        long outrasContas = consultas.outrasContasNoDispositivo(
                transacao.contaOrigemId(), transacao.dispositivoId());
        return outrasContas >= minimoOutrasContas;
    }
}
