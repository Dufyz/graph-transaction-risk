package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.RiskDecision;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code transaction.decided} da API → linha de {@code risk_decision} e ligações em
 * {@code risk_decision_rule}. {@code payload.canonicalId} é o UUID da <b>transação</b> avaliada
 * (a decisão não tem ID próprio); {@code payload.data} traz {@code score} (inteiro de 0 a 100),
 * {@code decision} ({@code APROVAR}, {@code REVISAR} ou {@code BLOQUEAR}), {@code evaluatedAt} e,
 * opcionalmente, {@code rules}.
 *
 * <p>{@code rules} ausente, nulo ou vazio significa nenhuma regra disparada. Códigos em branco são
 * ignorados e os repetidos aparecem uma vez só, na ordem da primeira ocorrência. Os códigos não são
 * conferidos aqui (o tradutor não acessa banco): quem os procura no catálogo é o
 * {@code EscritorNegocio}, que também trata o código especial {@code TEMPO_ESGOTADO}.
 *
 * <p>A escrita usa a ação {@code INSERIR}: o escritor faz upsert por {@code transaction_id}, ordenado
 * por {@code evaluated_at}.
 */
public final class TradutorApiRiskDecision implements TradutorApi<RiskDecision> {

    /** Único {@code eventType} aceito. */
    public static final String DECIDIDA = "transaction.decided";

    /** Decisões aceitas (as do motor de regras, docs/regras-risco.md, seção 3). */
    static final Set<String> DECISOES = Set.of("APROVAR", "REVISAR", "BLOQUEAR");

    static final int SCORE_MINIMO = 0;
    static final int SCORE_MAXIMO = 100;

    @Override
    public String entityType() {
        return EscritaNegocio.RISK_DECISION;
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(DECIDIDA);
    }

    @Override
    public TraducaoApi<RiskDecision> paraCanonico(CrudOperation evento) {
        Dados.exigirApi(evento);
        if (!entityType().equals(evento.entityType()) || !DECIDIDA.equals(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor da API de " + entityType());
        }
        UUID transacao = Dados.canonicalIdDoPayload(evento);
        Map<String, Object> dados = evento.payload().data();
        int score = Dados.inteiro(dados, "score");
        if (score < SCORE_MINIMO || score > SCORE_MAXIMO) {
            throw new DadoInvalidoException("score deveria estar entre " + SCORE_MINIMO + " e " + SCORE_MAXIMO
                    + ": " + score);
        }
        String decisao = Dados.texto(dados, "decision");
        if (!DECISOES.contains(decisao)) {
            throw new DadoInvalidoException("decision deveria ser APROVAR, REVISAR ou BLOQUEAR: " + decisao);
        }
        RiskDecision decisaoRisco = new RiskDecision(transacao, score, decisao,
                Dados.instante(dados, "evaluatedAt"), regras(dados.get("rules")));
        return new TraducaoApi<>(Acao.INSERIR, entityType(), transacao, evento.occurredAt(), decisaoRisco);
    }

    @Override
    public EscritaNegocio paraPostgres(TraducaoApi<RiskDecision> traducao) {
        RiskDecision d = traducao.entidade();
        Map<String, Object> campos = new LinkedHashMap<>();
        campos.put("score", d.score());
        campos.put("decision", d.decision());
        campos.put("evaluated_at", d.evaluatedAt());
        Map<String, Referencia> chaves = Map.of("transaction_id", new Referencia("Transaction", d.transactionId()));
        return new EscritaNegocio(entityType(), traducao.acao(), d.transactionId(), traducao.occurredAt(),
                campos, chaves, null, d.rules());
    }

    /** {@code rules}: lista de textos; ausente → vazia; sem brancos nem repetidos. */
    private static List<String> regras(Object valor) {
        if (valor == null) {
            return List.of();
        }
        if (!(valor instanceof Collection<?> lista)) {
            throw new DadoInvalidoException("rules deveria ser uma lista de códigos, veio: " + valor);
        }
        Set<String> codigos = new LinkedHashSet<>();
        for (Object item : lista) {
            if (item == null) {
                continue;
            }
            if (item instanceof Map<?, ?> || item instanceof Collection<?>) {
                throw new DadoInvalidoException("rules deveria conter só códigos (texto), veio: " + item);
            }
            String codigo = item.toString().strip();
            if (!codigo.isEmpty()) {
                codigos.add(codigo);
            }
        }
        return new ArrayList<>(codigos);
    }
}
