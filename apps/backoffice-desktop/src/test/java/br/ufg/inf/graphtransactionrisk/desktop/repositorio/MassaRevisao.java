package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Cliente;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Conta;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.DecisaoRisco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Endereco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.RegraRisco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.Transacao;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public final class MassaRevisao {

    private MassaRevisao() {
    }

    public static EntityManagerFactory bancoEmMemoria(String nome) {
        return Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:" + nome + ";DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
    }

    public static Long decisao(EntityManagerFactory fabrica, String prefixo, Decisao decisao, int score,
                               Instant avaliadaEm, String... regras) {
        try (EntityManager em = fabrica.createEntityManager()) {
            em.getTransaction().begin();
            Conta origem = conta(em, prefixo + "-o");
            Conta destino = conta(em, prefixo + "-d");
            Transacao t = new Transacao();
            t.setOrigem(origem);
            t.setDestino(destino);
            t.setAmount(new BigDecimal("5200.00"));
            t.setChannel("app");
            t.setTimestamp(avaliadaEm.minusSeconds(1));
            em.persist(t);
            DecisaoRisco d = new DecisaoRisco();
            d.setTransacao(t);
            d.setScore(score);
            d.setDecision(decisao);
            d.setEvaluatedAt(avaliadaEm);
            for (String codigo : regras) {
                RegraRisco regra = new RegraRisco();
                regra.setCode(prefixo + "-" + codigo);
                regra.setDescription(codigo);
                regra.setWeight(10);
                em.persist(regra);
                d.getRegras().add(regra);
            }
            em.persist(d);
            em.getTransaction().commit();
            return t.getId();
        }
    }

    public static Decisao decisaoGravada(EntityManagerFactory fabrica, Long transacaoId) {
        try (EntityManager em = fabrica.createEntityManager()) {
            return em.find(DecisaoRisco.class, transacaoId).getDecision();
        }
    }

    private static Conta conta(EntityManager em, String numero) {
        Endereco endereco = new Endereco();
        endereco.setStreet("Rua A");
        endereco.setNumber("1");
        endereco.setCity("Goiânia");
        endereco.setState("GO");
        endereco.setZipCode("74000-000");
        Cliente cliente = new Cliente();
        cliente.setName("Cliente " + numero);
        cliente.setDocument("doc-" + numero);
        cliente.setEndereco(endereco);
        em.persist(cliente);
        Conta conta = new Conta();
        conta.setCliente(cliente);
        conta.setNumber(numero);
        em.persist(conta);
        return conta;
    }
}
