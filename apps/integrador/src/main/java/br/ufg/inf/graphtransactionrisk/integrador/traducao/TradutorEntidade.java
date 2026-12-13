package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Base dos tradutores de entidades com ID próprio ({@code payload.pgId}): resolve o UUID pelo
 * mapeador e trata a remoção ({@code DETACH DELETE} do nó; o mapeamento é mantido, regra 6 de
 * docs/mapeamento-ids.md).
 */
abstract class TradutorEntidade<T> implements Tradutor<T> {

    private final String entityType;
    private final Set<String> eventTypes;
    private final String tipoRemocao;

    /**
     * @param tipoRemocao {@code eventType} de remoção, ou {@code null} se a entidade não é removida
     */
    TradutorEntidade(String entityType, Set<String> gravacao, String tipoRemocao) {
        this.entityType = entityType;
        this.tipoRemocao = tipoRemocao;
        Set<String> todos = new HashSet<>(gravacao);
        if (tipoRemocao != null) {
            todos.add(tipoRemocao);
        }
        this.eventTypes = Set.copyOf(todos);
    }

    @Override
    public final String entityType() {
        return entityType;
    }

    @Override
    public final Set<String> eventTypes() {
        return eventTypes;
    }

    @Override
    public final Traducao<T> paraCanonico(CrudOperation evento, MapeadorIds ids) {
        Dados.exigirDesktop(evento);
        if (!entityType.equals(evento.entityType()) || !eventTypes.contains(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor de " + entityType);
        }
        long pgId = Dados.pgIdDoPayload(evento);
        UUID id = ids.resolverOuCriar(entityType, pgId);
        if (evento.eventType().equals(tipoRemocao)) {
            return new Traducao<>(Traducao.Acao.REMOVER, entityType, pgId, soId(id));
        }
        return new Traducao<>(Traducao.Acao.GRAVAR, entityType, pgId, montar(id, evento.payload().data(), ids));
    }

    @Override
    public final List<ComandoNeo4j> paraNeo4j(Traducao<T> traducao) {
        UUID id = idDe(traducao.entidade());
        if (traducao.acao() == Traducao.Acao.REMOVER) {
            return List.of(new ComandoNeo4j(
                    "MATCH (n:" + entityType + " {id: $id}) DETACH DELETE n", Map.of("id", id.toString())));
        }
        return List.of(gravar(traducao.entidade(), traducao.pgId()));
    }

    /** Entidade completa a partir de {@code payload.data}. */
    abstract T montar(UUID id, Map<String, Object> dados, MapeadorIds ids);

    /** Entidade só com o ID, para remoção. */
    abstract T soId(UUID id);

    abstract UUID idDe(T entidade);

    /** Upsert idempotente da entidade. */
    abstract ComandoNeo4j gravar(T entidade, long pgId);
}
