package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.canonico.TransactionReview;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TradutorRiskDecision implements Tradutor<TransactionReview> {

    public static final String REVISADA = "transaction.reviewed";

    static final Set<String> DECISOES_DO_ANALISTA = Set.of("APROVAR", "BLOQUEAR");

    static final String REVISAR = """
            MERGE (t:Transaction {id: $id})
            WITH t
            WHERE t.reviewedAt IS NULL OR t.reviewedAt <= datetime($reviewedAt)
            SET t.decision = $decision,
                t.reviewedAt = datetime($reviewedAt)""";

    @Override
    public String entityType() {
        return "RiskDecision";
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(REVISADA);
    }

    @Override
    public Traducao<TransactionReview> paraCanonico(CrudOperation evento, MapeadorIds ids) {
        Dados.exigirDesktop(evento);
        if (!entityType().equals(evento.entityType()) || !eventTypes().contains(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor de " + entityType());
        }
        long pgId = Dados.pgIdDoPayload(evento);
        Map<String, Object> dados = evento.payload().data();
        String decisao = Dados.texto(dados, "decision");
        if (!DECISOES_DO_ANALISTA.contains(decisao)) {
            throw new DadoInvalidoException("decision do analista deveria ser APROVAR ou BLOQUEAR: " + decisao);
        }
        TransactionReview revisao = new TransactionReview(ids.resolverOuCriar("Transaction", pgId), decisao,
                Dados.instante(dados, "reviewedAt"));
        return new Traducao<>(Traducao.Acao.GRAVAR, entityType(), null, revisao);
    }

    @Override
    public List<ComandoNeo4j> paraNeo4j(Traducao<TransactionReview> traducao) {
        TransactionReview revisao = traducao.entidade();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", revisao.transactionId().toString());
        p.put("decision", revisao.decision());
        p.put("reviewedAt", revisao.reviewedAt().toString());
        return List.of(new ComandoNeo4j(REVISAR, p));
    }
}
