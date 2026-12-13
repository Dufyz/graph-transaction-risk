package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.DecisaoRisco;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Fila de revisão do analista.
 *
 * <p>Lista as transações com decisão {@code REVISAR} e registra a decisão do analista. Aprovar ou bloquear grava a nova decisão no PostgreSQL e publica {@code transaction.reviewed}, que o integrador leva ao Neo4j.
 */
public class RevisaoServico {

    /**
     * {@code eventType} da decisão do analista.
     */
    public static final String TIPO_EVENTO = "transaction.reviewed";
    /**
     * {@code entityType} da decisão do analista.
     */
    public static final String ENTIDADE = "RiskDecision";

    private static final System.Logger LOG = System.getLogger(RevisaoServico.class.getName());

    private final EntityManagerFactory fabrica;
    private final PublicadorEventos publicador;

    /**
     * Cria o serviço.
     *
     * @param fabrica fábrica de persistência
     * @param publicador destino do evento da decisão
     */
    public RevisaoServico(EntityManagerFactory fabrica, PublicadorEventos publicador) {
        this.fabrica = fabrica;
        this.publicador = publicador;
    }

    /**
     * Lista as decisões {@code REVISAR}, da mais antiga para a mais nova, com transação, contas e regras já carregadas.
     *
     * @return fila de revisão
     */
    public List<DecisaoRisco> listarPendentes() {
        try (EntityManager em = fabrica.createEntityManager()) {
            return em.createQuery("""
                            select distinct d from DecisaoRisco d
                            join fetch d.transacao t
                            join fetch t.origem
                            join fetch t.destino
                            left join fetch d.regras
                            where d.decision = :revisar
                            order by d.evaluatedAt""", DecisaoRisco.class)
                    .setParameter("revisar", Decisao.REVISAR)
                    .getResultList();
        }
    }

    /**
     * Registra a decisão do analista numa transação que aguarda revisão.
     *
     * <p>A decisão é gravada com bloqueio da linha, então duas revisões simultâneas da mesma transação não se sobrepõem. Se a publicação do evento falhar, a decisão continua gravada e o erro vai para o log.
     *
     * @param transacaoId ID da transação no PostgreSQL
     * @param decisao {@code APROVAR} ou {@code BLOQUEAR}
     * @return o evento publicado
     * @throws IllegalArgumentException se a decisão não for aprovar nem bloquear
     * @throws IllegalStateException se a transação não tem decisão de risco ou já foi revisada
     */
    public EventoCrud decidir(Long transacaoId, Decisao decisao) {
        Objects.requireNonNull(transacaoId, "transacaoId");
        if (decisao != Decisao.APROVAR && decisao != Decisao.BLOQUEAR) {
            throw new IllegalArgumentException("O analista só pode aprovar ou bloquear a transação.");
        }
        EventoCrud evento;
        try (EntityManager em = fabrica.createEntityManager()) {
            EntityTransaction tx = em.getTransaction();
            tx.begin();
            try {
                DecisaoRisco atual = em.find(DecisaoRisco.class, transacaoId, LockModeType.PESSIMISTIC_WRITE);
                if (atual == null) {
                    throw new IllegalStateException("A transação " + transacaoId + " não tem decisão de risco.");
                }
                if (atual.getDecision() != Decisao.REVISAR) {
                    throw new IllegalStateException("A transação " + transacaoId + " já foi revisada ("
                            + atual.getDecision() + ").");
                }
                atual.setDecision(decisao);
                evento = EventoCrud.novo(TIPO_EVENTO, ENTIDADE, transacaoId,
                        ConversoresEvento.campos("decision", decisao, "reviewedAt", Instant.now()));
                tx.commit();
            } catch (RuntimeException e) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw e;
            }
        }
        try {
            publicador.publicar(evento);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha ao publicar o evento " + evento.tipoEvento() + " (pgId=" + evento.pgId() + ")", e);
        }
        return evento;
    }
}
