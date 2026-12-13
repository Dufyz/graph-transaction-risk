package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import br.ufg.inf.graphtransactionrisk.riskengine.Regra;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;

import java.time.Duration;
import java.util.Objects;

/**
 * {@code CICLO}: a transação fecha um ciclo de transferências.
 *
 * <p>Dispara quando já existe, nos últimos {@code janela} (padrão 7 dias), um caminho de
 * transferências da conta de destino de volta à conta de origem. Somando a transação avaliada
 * (origem → destino), o ciclo passa por {@code minContas} a {@code maxContas} contas (padrão 3 a 5);
 * por isso o caminho procurado tem de {@code minContas - 1} a {@code maxContas - 1} transferências.
 * Transferência de uma conta para ela mesma não dispara.
 */
public class RegraCiclo implements Regra {

    /** Código da regra. */
    public static final String CODIGO = "CICLO";

    /** Peso somado ao score: 40. */
    public static final int PESO = 40;

    /** Janela padrão em que as transferências do caminho são procuradas: 7 dias. */
    public static final Duration JANELA_PADRAO = Duration.ofDays(7);

    /** Menor ciclo considerado, em contas, por padrão. */
    public static final int MIN_CONTAS_PADRAO = 3;

    /** Maior ciclo considerado, em contas, por padrão. */
    public static final int MAX_CONTAS_PADRAO = 5;

    private final ConsultasGrafo consultas;
    private final Duration janela;
    private final int minContas;
    private final int maxContas;

    /**
     * Regra com os parâmetros padrão: 7 dias, ciclos de 3 a 5 contas.
     *
     * @param consultas acesso ao grafo
     */
    public RegraCiclo(ConsultasGrafo consultas) {
        this(consultas, JANELA_PADRAO, MIN_CONTAS_PADRAO, MAX_CONTAS_PADRAO);
    }

    /**
     * Regra com parâmetros próprios.
     *
     * @param consultas acesso ao grafo
     * @param janela    até quanto tempo antes da transação as transferências do caminho são aceitas
     * @param minContas menor ciclo, em contas, incluindo origem e destino
     * @param maxContas maior ciclo, em contas
     * @throws IllegalArgumentException se não valer {@code 2 <= minContas <= maxContas}
     */
    public RegraCiclo(ConsultasGrafo consultas, Duration janela, int minContas, int maxContas) {
        this.consultas = Objects.requireNonNull(consultas, "consultas");
        this.janela = Objects.requireNonNull(janela, "janela");
        if (minContas < 2 || minContas > maxContas) {
            throw new IllegalArgumentException("deve valer 2 <= minContas <= maxContas");
        }
        this.minContas = minContas;
        this.maxContas = maxContas;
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
     * <p>Consulta {@link ConsultasGrafo#existeCaminho} do destino até a origem.
     */
    @Override
    public boolean dispara(Transacao transacao) {
        if (transacao.contaOrigemId().equals(transacao.contaDestinoId())) {
            return false;
        }
        // A transação avaliada fecha o ciclo, então o caminho de volta tem uma transferência a menos que o número de contas.
        return consultas.existeCaminho(
                transacao.contaDestinoId(),
                transacao.contaOrigemId(),
                transacao.momento().minus(janela),
                minContas - 1,
                maxContas - 1);
    }
}
