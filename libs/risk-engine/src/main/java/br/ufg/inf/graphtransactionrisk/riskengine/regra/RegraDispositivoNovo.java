package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import br.ufg.inf.graphtransactionrisk.riskengine.Regra;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code DISPOSITIVO_NOVO}: a conta de origem está usando um dispositivo novo.
 *
 * <p>Dispara quando a conta nunca usou o dispositivo da transação, ou quando o primeiro uso foi há
 * menos de {@code janela} (padrão 24 horas) antes do momento da transação. Um primeiro uso
 * exatamente no limite da janela não conta como novo. Sem dispositivo na transação, não dispara.
 */
public class RegraDispositivoNovo implements Regra {

    /** Código da regra. */
    public static final String CODIGO = "DISPOSITIVO_NOVO";

    /** Peso somado ao score: 20. */
    public static final int PESO = 20;

    /** Janela padrão em que um dispositivo ainda é considerado novo: 24 horas. */
    public static final Duration JANELA_PADRAO = Duration.ofHours(24);

    private final ConsultasGrafo consultas;
    private final Duration janela;

    /**
     * Regra com a janela padrão de 24 horas.
     *
     * @param consultas acesso ao grafo
     */
    public RegraDispositivoNovo(ConsultasGrafo consultas) {
        this(consultas, JANELA_PADRAO);
    }

    /**
     * Regra com janela própria.
     *
     * @param consultas acesso ao grafo
     * @param janela    por quanto tempo após o primeiro uso o dispositivo ainda é novo
     */
    public RegraDispositivoNovo(ConsultasGrafo consultas, Duration janela) {
        this.consultas = Objects.requireNonNull(consultas, "consultas");
        this.janela = Objects.requireNonNull(janela, "janela");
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
     * <p>Consulta {@link ConsultasGrafo#primeiroUsoDispositivo}.
     */
    @Override
    public boolean dispara(Transacao transacao) {
        if (transacao.dispositivoId() == null) {
            return false;
        }
        Optional<Instant> primeiroUso = consultas.primeiroUsoDispositivo(
                transacao.contaOrigemId(), transacao.dispositivoId());
        return primeiroUso
                .map(uso -> uso.isAfter(transacao.momento().minus(janela)))
                .orElse(true);
    }
}
