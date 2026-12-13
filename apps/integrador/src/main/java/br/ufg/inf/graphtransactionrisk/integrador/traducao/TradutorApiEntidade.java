package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Base dos tradutores da API para entidades com ID próprio ({@code payload.canonicalId}):
 * {@code <prefixo>.created} → {@code INSERIR}, {@code .updated} → {@code ATUALIZAR} e
 * {@code .deleted} → {@code EXCLUIR} (só o UUID; {@code data} é ignorado).
 */
abstract class TradutorApiEntidade<T> implements TradutorApi<T> {

    private final String entityType;
    private final String criacao;
    private final String remocao;
    private final Set<String> eventTypes;

    /**
     * @param atualizacao {@code eventType} de atualização, ou {@code null} se não existe
     * @param remocao     {@code eventType} de remoção, ou {@code null} se não existe
     */
    TradutorApiEntidade(String entityType, String criacao, String atualizacao, String remocao) {
        this.entityType = entityType;
        this.criacao = criacao;
        this.remocao = remocao;
        Set<String> todos = new HashSet<>();
        todos.add(criacao);
        if (atualizacao != null) {
            todos.add(atualizacao);
        }
        if (remocao != null) {
            todos.add(remocao);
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
    public final TraducaoApi<T> paraCanonico(CrudOperation evento) {
        Dados.exigirApi(evento);
        if (!entityType.equals(evento.entityType()) || !eventTypes.contains(evento.eventType())) {
            throw new DadoInvalidoException("evento " + evento.eventType() + "/" + evento.entityType()
                    + " não é tratado pelo tradutor da API de " + entityType);
        }
        UUID id = Dados.canonicalIdDoPayload(evento);
        if (evento.eventType().equals(remocao)) {
            return new TraducaoApi<>(Acao.EXCLUIR, entityType, id, evento.occurredAt(), soId(id));
        }
        boolean criando = evento.eventType().equals(criacao);
        return new TraducaoApi<>(criando ? Acao.INSERIR : Acao.ATUALIZAR, entityType, id, evento.occurredAt(),
                montar(id, evento.payload().data(), criando));
    }

    @Override
    public final EscritaNegocio paraPostgres(TraducaoApi<T> traducao) {
        if (traducao.acao() == Acao.EXCLUIR) {
            return new EscritaNegocio(entityType, Acao.EXCLUIR, traducao.canonicalId(), traducao.occurredAt(),
                    Map.of(), Map.of(), null);
        }
        return escrita(traducao);
    }

    /**
     * Entidade completa a partir de {@code payload.data}.
     *
     * @param criacao se o evento é o de criação (alguns campos só são obrigatórios nele)
     */
    abstract T montar(UUID id, Map<String, Object> dados, boolean criacao);

    /** Entidade só com o ID, para remoção. */
    abstract T soId(UUID id);

    /** Escrita de criação ou atualização. */
    abstract EscritaNegocio escrita(TraducaoApi<T> traducao);
}
