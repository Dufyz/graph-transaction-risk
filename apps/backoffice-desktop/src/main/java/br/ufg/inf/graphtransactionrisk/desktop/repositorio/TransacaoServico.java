package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Dispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivo;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.UsoDispositivoId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Registra uma transação e o vínculo da conta de origem com o dispositivo na mesma transação de banco.
 *
 * <p>Depois do commit publica {@code account_device.linked} (primeiro uso do dispositivo pela conta), se for o caso, e {@code transaction.created}.
 */
public class TransacaoServico {

    private static final System.Logger LOG = System.getLogger(TransacaoServico.class.getName());

    private final EntityManagerFactory fabrica;
    private final PublicadorEventos publicador;

    /**
     * Cria o serviço.
     *
     * @param fabrica fábrica de persistência
     * @param publicador destino dos eventos
     */
    public TransacaoServico(EntityManagerFactory fabrica, PublicadorEventos publicador) {
        this.fabrica = fabrica;
        this.publicador = publicador;
    }

    /**
     * Grava a transação. Se ela tem dispositivo, cria o vínculo conta-dispositivo ou atualiza a data do último uso.
     *
     * @param transacao transação a gravar
     * @return a transação gravada, já com o ID gerado
     */
    public Transacao registrar(Transacao transacao) {
        List<EventoCrud> eventos = new ArrayList<>();
        try (EntityManager em = fabrica.createEntityManager()) {
            EntityTransaction tx = em.getTransaction();
            tx.begin();
            try {
                em.persist(transacao);
                if (transacao.getDispositivo() != null) {
                    eventos.add(registrarUso(em, transacao));
                }
                eventos.add(EventoCrud.novo(
                        ConversoresEvento.TRANSACAO.tipoEvento(Operacao.CRIADO),
                        ConversoresEvento.TRANSACAO.entidade(),
                        ConversoresEvento.TRANSACAO.pgId(transacao),
                        ConversoresEvento.TRANSACAO.dados(transacao, Operacao.CRIADO)));
                tx.commit();
            } catch (RuntimeException e) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw e;
            }
        }
        eventos.forEach(this::publicar);
        return transacao;
    }

    private EventoCrud registrarUso(EntityManager em, Transacao transacao) {
        Long contaId = transacao.getOrigem().getId();
        Long dispositivoId = transacao.getDispositivo().getId();
        Instant momento = transacao.getTimestamp();
        UsoDispositivo uso = em.find(UsoDispositivo.class, new UsoDispositivoId(contaId, dispositivoId));
        Operacao operacao;
        if (uso == null) {
            uso = new UsoDispositivo();
            uso.setConta(em.getReference(Conta.class, contaId));
            uso.setDispositivo(em.getReference(Dispositivo.class, dispositivoId));
            uso.setFirstSeen(momento);
            uso.setLastSeen(momento);
            em.persist(uso);
            operacao = Operacao.CRIADO;
        } else {
            if (momento.isAfter(uso.getLastSeen())) {
                uso.setLastSeen(momento);
            }
            operacao = Operacao.ATUALIZADO;
        }
        ConversorEvento<UsoDispositivo> conversor = ConversoresEvento.USO_DISPOSITIVO;
        return EventoCrud.novo(conversor.tipoEvento(operacao), conversor.entidade(), conversor.pgId(uso),
                conversor.dados(uso, operacao));
    }

    private void publicar(EventoCrud evento) {
        try {
            publicador.publicar(evento);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha ao publicar o evento " + evento.tipoEvento() + " (pgId=" + evento.pgId() + ")", e);
        }
    }
}
