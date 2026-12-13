package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds;
import br.ufg.inf.graphtransactionrisk.integrador.neo4j.ComandoNeo4j;
import java.util.List;
import java.util.Set;

/**
 * Message Translator de uma entidade, em dois passos: evento do desktop → objeto canônico
 * ({@link #paraCanonico}) e objeto canônico → comandos Cypher ({@link #paraNeo4j}).
 *
 * <p>Tradutores são puros: o único acesso externo é o {@link MapeadorIds}, usado para converter os
 * {@code pgId} (da própria entidade e das chaves estrangeiras) em UUID canônico. Dados ausentes ou
 * inválidos geram {@link DadoInvalidoException}.
 *
 * @param <T> entidade canônica
 */
public interface Tradutor<T> {

    /**
     * {@code entityType} do envelope tratado por este tradutor (ex.: {@code Customer}).
     *
     * @return o nome canônico da entidade
     */
    String entityType();

    /**
     * {@code eventType} aceitos (ex.: {@code customer.created}).
     *
     * @return os tipos de evento; a rota trata os demais como evento inválido
     */
    Set<String> eventTypes();

    /**
     * Passo 1: evento do desktop → entidade canônica, com os IDs já resolvidos.
     *
     * @param evento evento com {@code source} {@code desktop}
     * @param ids    mapeador usado para converter {@code pgId} em UUID (cria o mapeamento se faltar)
     * @return a entidade canônica e a ação
     * @throws DadoInvalidoException se o evento não for do desktop, não for deste tradutor ou tiver
     *                               campo ausente ou inválido
     */
    Traducao<T> paraCanonico(CrudOperation evento, MapeadorIds ids);

    /**
     * Passo 2: entidade canônica → comandos Cypher idempotentes (docs/modelo-grafo.md, seção 6).
     *
     * @param traducao resultado do passo 1
     * @return comandos a executar em uma única transação
     */
    List<ComandoNeo4j> paraNeo4j(Traducao<T> traducao);

    /**
     * Os dois passos de uma vez.
     *
     * @param evento evento com {@code source} {@code desktop}
     * @param ids    mapeador de IDs
     * @return comandos a executar em uma única transação
     */
    default List<ComandoNeo4j> traduzir(CrudOperation evento, MapeadorIds ids) {
        return paraNeo4j(paraCanonico(evento, ids));
    }
}
