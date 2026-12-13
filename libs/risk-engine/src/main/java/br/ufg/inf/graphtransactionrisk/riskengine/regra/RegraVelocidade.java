package br.ufg.inf.graphtransactionrisk.riskengine.regra;

import br.ufg.inf.graphtransactionrisk.riskengine.ConsultasGrafo;
import br.ufg.inf.graphtransactionrisk.riskengine.Regra;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;

import java.time.Duration;
import java.util.Objects;

/**
 * {@code VELOCIDADE}: a conta de origem enviou muitas transações em pouco tempo.
 *
 * <p>Dispara quando a conta enviou pelo menos {@code minimo} transações (padrão 5) no intervalo
 * {@code [momento - janela, momento)} (padrão 1 hora). O fim do intervalo é exclusivo, então a
 * própria transação avaliada não é contada, mesmo que já esteja no grafo.
 */
public class RegraVelocidade implements Regra {

    /** Código da regra. */
    public static final String CODIGO = "VELOCIDADE";

    /** Peso somado ao score: 25. */
    public static final int PESO = 25;

    /** Janela padrão da contagem: 1 hora. */
    public static final Duration JANELA_PADRAO = Duration.ofHours(1);

    /** Quantidade padrão de envios na janela a partir da qual a regra dispara. */
    public static final long MINIMO_PADRAO = 5;

    private final ConsultasGrafo consultas;
    private final Duration janela;
    private final long minimo;

    /**
     * Regra com os parâmetros padrão: 5 envios em 1 hora.
     *
     * @param consultas acesso ao grafo
     */
    public RegraVelocidade(ConsultasGrafo consultas) {
        this(consultas, JANELA_PADRAO, MINIMO_PADRAO);
    }

    /**
     * Regra com parâmetros próprios.
     *
     * @param consultas acesso ao grafo
     * @param janela    tamanho da janela de contagem, terminando no momento da transação
     * @param minimo    quantidade de envios na janela a partir da qual a regra dispara
     */
    public RegraVelocidade(ConsultasGrafo consultas, Duration janela, long minimo) {
        this.consultas = Objects.requireNonNull(consultas, "consultas");
        this.janela = Objects.requireNonNull(janela, "janela");
        this.minimo = minimo;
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
     * <p>Consulta {@link ConsultasGrafo#transacoesEnviadas}.
     */
    @Override
    public boolean dispara(Transacao transacao) {
        long enviadas = consultas.transacoesEnviadas(
                transacao.contaOrigemId(), transacao.momento().minus(janela), transacao.momento());
        return enviadas >= minimo;
    }
}
