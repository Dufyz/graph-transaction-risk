package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RestricoesEsquemaTest {

    private static EntityManagerFactory fabrica;

    @BeforeAll
    static void sobeBanco() {
        fabrica = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:restricoes;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
    }

    @AfterAll
    static void fecha() {
        fabrica.close();
    }

    private static void emTransacao(Consumer<EntityManager> acao) {
        try (EntityManager em = fabrica.createEntityManager()) {
            em.getTransaction().begin();
            try {
                acao.accept(em);
                em.getTransaction().commit();
            } catch (RuntimeException e) {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
                throw e;
            }
        }
    }

    private static Endereco endereco() {
        Endereco e = new Endereco();
        e.setStreet("Rua A");
        e.setNumber("1");
        e.setCity("Goiânia");
        e.setState("GO");
        e.setZipCode("74000-000");
        return e;
    }

    private static Cliente cliente(String documento) {
        Cliente c = new Cliente();
        c.setName("Maria");
        c.setDocument(documento);
        c.setEndereco(endereco());
        return c;
    }

    @Test
    void valoresPadraoDasEntidades() {
        assertEquals(StatusConta.ATIVA, new Conta().getStatus());
        assertEquals("BRL", new Transacao().getCurrency());
        assertEquals(0, new DecisaoRisco().getRegras().size());
    }

    @Test
    void documentoDeClienteDeveSerUnico() {
        emTransacao(em -> em.persist(cliente("unico-1")));

        assertThrows(RuntimeException.class, () -> emTransacao(em -> em.persist(cliente("unico-1"))));
    }

    @Test
    void numeroDeContaEFingerprintDeveSerUnicos() {
        emTransacao(em -> {
            Cliente c = cliente("unico-2");
            em.persist(c);
            Conta conta = new Conta();
            conta.setCliente(c);
            conta.setNumber("0001-unico");
            em.persist(conta);
            Dispositivo d = new Dispositivo();
            d.setFingerprint("fp-unico");
            em.persist(d);
        });

        assertThrows(RuntimeException.class, () -> emTransacao(em -> {
            Conta conta = new Conta();
            conta.setCliente(em.createQuery("select c from Cliente c where c.document = 'unico-2'", Cliente.class)
                    .getSingleResult());
            conta.setNumber("0001-unico");
            em.persist(conta);
        }));
        assertThrows(RuntimeException.class, () -> emTransacao(em -> {
            Dispositivo d = new Dispositivo();
            d.setFingerprint("fp-unico");
            em.persist(d);
        }));
    }

    @Test
    void contaExigeTitular() {
        assertThrows(RuntimeException.class, () -> emTransacao(em -> {
            Conta conta = new Conta();
            conta.setNumber("sem-titular");
            em.persist(conta);
        }));
    }

    @Test
    void transacaoExigeOrigemDestinoValorECanal() {
        assertThrows(RuntimeException.class, () -> emTransacao(em -> {
            Transacao t = new Transacao();
            t.setAmount(new BigDecimal("1.00"));
            t.setChannel("app");
            em.persist(t);
        }));
    }

    @Test
    void chaveCompostaDeUsoDeDispositivoComparaPorConteudo() {
        UsoDispositivoId a = new UsoDispositivoId(1L, 2L);

        assertEquals(a, new UsoDispositivoId(1L, 2L));
        assertEquals(a.hashCode(), new UsoDispositivoId(1L, 2L).hashCode());
        assertNotEquals(a, new UsoDispositivoId(1L, 3L));
        assertNotEquals(a, new UsoDispositivoId(2L, 2L));
        assertNotEquals(a, "outro tipo");
    }
}
