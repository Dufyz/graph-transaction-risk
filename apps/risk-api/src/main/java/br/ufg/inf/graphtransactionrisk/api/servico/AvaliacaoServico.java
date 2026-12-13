package br.ufg.inf.graphtransactionrisk.api.servico;

import br.ufg.inf.graphtransactionrisk.api.dto.AvaliacaoRequisicao;
import br.ufg.inf.graphtransactionrisk.api.dto.AvaliacaoResposta;
import br.ufg.inf.graphtransactionrisk.api.repositorio.TransacaoRepositorio;
import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.common.publicador.PublicadorRedis;
import br.ufg.inf.graphtransactionrisk.riskengine.AvaliacaoRisco;
import br.ufg.inf.graphtransactionrisk.riskengine.MotorRisco;
import br.ufg.inf.graphtransactionrisk.riskengine.Transacao;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Avalia transações com o motor de regras, grava a decisão no grafo e a publica para o integrador. */
@Service
public class AvaliacaoServico {

    private static final String MOEDA_PADRAO = "BRL";
    static final String EVENTO_DECIDIDA = "transaction.decided";
    static final String ENTIDADE_DECISAO = "RiskDecision";

    private final MotorRisco motor;
    private final TransacaoRepositorio transacoes;
    private final PublicadorRedis publicador;

    /**
     * Cria o serviço.
     *
     * @param motor      motor de regras de risco
     * @param transacoes repositório de transações do grafo
     * @param publicador publicador dos eventos da API em {@code spd.neo.events}
     */
    public AvaliacaoServico(MotorRisco motor, TransacaoRepositorio transacoes, PublicadorRedis publicador) {
        this.motor = motor;
        this.transacoes = transacoes;
        this.publicador = publicador;
    }

    /**
     * Resposta da avaliação e quanto tempo cada etapa levou no servidor: o motor de regras (limitado
     * pelo tempo limite, {@code risco.tempo-limite-ms}) e a gravação da decisão no Neo4j, que vem
     * depois e fica fora desse limite.
     */
    /**
     * Resultado da avaliação com os tempos.
     *
     * @param resposta resposta da avaliação
     * @param motor    tempo do motor de regras
     * @param gravacao tempo da gravação da decisão no Neo4j
     */
    public record AvaliacaoCronometrada(AvaliacaoResposta resposta, Duration motor, Duration gravacao) {
    }

    /**
     * Avalia a transação.
     *
     * @param req dados da transação
     * @return a decisão
     */
    public AvaliacaoResposta avaliar(AvaliacaoRequisicao req) {
        return avaliarCronometrado(req).resposta();
    }

    /**
     * Avalia a transação, grava a decisão se ela existe no grafo e publica {@code transaction.decided}.
     *
     * @param req dados da transação
     * @return a decisão e os tempos de cada etapa
     */
    public AvaliacaoCronometrada avaliarCronometrado(AvaliacaoRequisicao req) {
        Transacao transacao = new Transacao(
                req.id() == null || req.id().isBlank() ? UUID.randomUUID().toString() : req.id(),
                req.contaOrigemId(),
                req.contaDestinoId(),
                req.valor(),
                req.moeda() == null ? MOEDA_PADRAO : req.moeda(),
                req.momento() == null ? Instant.now() : req.momento(),
                req.canal(),
                req.dispositivoId());

        long inicio = System.nanoTime();
        AvaliacaoRisco avaliacao = motor.avaliar(transacao);
        long fimMotor = System.nanoTime();
        boolean gravada = transacoes.gravarDecisao(avaliacao.transacaoId(), avaliacao.score(),
                avaliacao.decisao().name()).isPresent();
        long fimGravacao = System.nanoTime();
        if (gravada) {
            publicarDecisao(avaliacao);
        }
        return new AvaliacaoCronometrada(AvaliacaoResposta.de(avaliacao),
                Duration.ofNanos(fimMotor - inicio), Duration.ofNanos(fimGravacao - fimMotor));
    }

    private void publicarDecisao(AvaliacaoRisco avaliacao) {
        try {
            UUID.fromString(avaliacao.transacaoId());
        } catch (IllegalArgumentException e) {
            return;
        }
        Instant avaliadaEm = Instant.now();
        Map<String, Object> dados = new LinkedHashMap<>();
        dados.put("score", avaliacao.score());
        dados.put("decision", avaliacao.decisao().name());
        dados.put("evaluatedAt", avaliadaEm.toString());
        dados.put("rules", avaliacao.regras());
        publicador.publicar(CrudOperation.daApi(EVENTO_DECIDIDA, ENTIDADE_DECISAO, avaliacao.transacaoId(),
                UUID.randomUUID(), dados));
    }
}
