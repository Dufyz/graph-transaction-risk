package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Repositório JPA genérico que publica um evento depois de cada criação, atualização ou exclusão confirmada.
 *
 * <p>Cada operação roda numa transação própria. O evento só sai depois do commit, e uma falha ao publicar é registrada em log sem desfazer a gravação.
 *
 * @param <T> entidade gerenciada
 * @param <ID> tipo da chave primária
 */
public class RepositorioGenerico<T, ID> {

    private static final System.Logger LOG = System.getLogger(RepositorioGenerico.class.getName());

    private final EntityManagerFactory fabrica;
    private final Class<T> tipo;
    private final ConversorEvento<T> conversor;
    private final PublicadorEventos publicador;

    /**
     * Cria o repositório de uma entidade.
     *
     * @param fabrica fábrica de persistência
     * @param tipo classe da entidade
     * @param conversor converte a entidade no evento; use {@link ConversorEvento#semEventos()} para não publicar
     * @param publicador destino dos eventos
     */
    public RepositorioGenerico(EntityManagerFactory fabrica, Class<T> tipo,
                               ConversorEvento<T> conversor, PublicadorEventos publicador) {
        this.fabrica = fabrica;
        this.tipo = tipo;
        this.conversor = conversor;
        this.publicador = publicador;
    }

    /**
     * Grava uma entidade nova e publica o evento de criação.
     *
     * @param entidade entidade a gravar
     * @return a entidade gravada, já com o ID gerado
     */
    public T criar(T entidade) {
        return executar(em -> {
            em.persist(entidade);
            return new Resultado<>(entidade, montarEvento(entidade, Operacao.CRIADO));
        });
    }

    /**
     * Grava as alterações de uma entidade e publica o evento de atualização.
     *
     * @param entidade entidade com os novos valores
     * @return a entidade gerenciada
     * @throws UnsupportedOperationException se o esquema de eventos não prevê atualização dessa entidade
     */
    public T atualizar(T entidade) {
        return executar(em -> {
            T gerenciada = em.merge(entidade);
            return new Resultado<>(gerenciada, montarEvento(gerenciada, Operacao.ATUALIZADO));
        });
    }

    /**
     * Exclui a entidade e publica o evento de exclusão.
     *
     * @param id chave da entidade
     * @return {@code true} se ela existia e foi excluída
     * @throws UnsupportedOperationException se o esquema de eventos não prevê exclusão dessa entidade
     */
    public boolean excluir(ID id) {
        return executar(em -> {
            T entidade = em.find(tipo, id);
            if (entidade == null) {
                return new Resultado<>(false, null);
            }
            EventoCrud evento = montarEvento(entidade, Operacao.EXCLUIDO);
            em.remove(entidade);
            return new Resultado<>(true, evento);
        });
    }

    /**
     * Busca uma entidade pela chave.
     *
     * @param id chave da entidade
     * @return a entidade, se existir
     */
    public Optional<T> buscarPorId(ID id) {
        try (EntityManager em = fabrica.createEntityManager()) {
            return Optional.ofNullable(em.find(tipo, id));
        }
    }

    /**
     * Lista todas as entidades da tabela.
     *
     * @return todas as entidades, sem ordem definida
     */
    public List<T> listarTodos() {
        try (EntityManager em = fabrica.createEntityManager()) {
            return em.createQuery("select e from " + tipo.getSimpleName() + " e", tipo).getResultList();
        }
    }

    /**
     * Executa uma consulta JPQL que devolve a entidade.
     *
     * @param jpql consulta a executar
     * @return resultado da consulta
     */
    public List<T> consultar(String jpql) {
        try (EntityManager em = fabrica.createEntityManager()) {
            return em.createQuery(jpql, tipo).getResultList();
        }
    }

    private <R> R executar(Function<EntityManager, Resultado<R>> operacao) {
        try (EntityManager em = fabrica.createEntityManager()) {
            EntityTransaction transacao = em.getTransaction();
            transacao.begin();
            Resultado<R> resultado;
            try {
                resultado = operacao.apply(em);
                transacao.commit();
            } catch (RuntimeException e) {
                if (transacao.isActive()) {
                    transacao.rollback();
                }
                throw e;
            }
            publicar(resultado.evento());
            return resultado.valor();
        }
    }

    private EventoCrud montarEvento(T entidade, Operacao operacao) {
        String tipoEvento = conversor.tipoEvento(operacao);
        if (tipoEvento == null) {
            return null;
        }
        return EventoCrud.novo(tipoEvento, conversor.entidade(), conversor.pgId(entidade),
                conversor.dados(entidade, operacao));
    }

    private void publicar(EventoCrud evento) {
        if (evento == null) {
            return;
        }
        try {
            publicador.publicar(evento);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha ao publicar o evento " + evento.tipoEvento() + " (pgId=" + evento.pgId() + ")", e);
        }
    }

    private record Resultado<R>(R valor, EventoCrud evento) {
    }
}
