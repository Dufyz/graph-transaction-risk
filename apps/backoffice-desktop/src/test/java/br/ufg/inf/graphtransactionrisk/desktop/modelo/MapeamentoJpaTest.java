package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MapeamentoJpaTest {

    private static EntityManagerFactory emf;

    @BeforeAll
    static void sobeBancoEmMemoria() {
        emf = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:mapeamento;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
    }

    @AfterAll
    static void fecha() {
        emf.close();
    }

    private static Endereco endereco() {
        Endereco e = new Endereco();
        e.setStreet("Av. Universitária");
        e.setNumber("1488");
        e.setCity("Goiânia");
        e.setState("GO");
        e.setZipCode("74605-010");
        return e;
    }

    @Test
    void persisteEReleOGrafoCompleto() {
        Long transacaoId;
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();

            Cliente cliente = new Cliente();
            cliente.setName("Maria");
            cliente.setDocument("123.456.789-00");
            cliente.setEndereco(endereco());
            em.persist(cliente);

            Conta origem = conta(cliente, "0001");
            Conta destino = conta(cliente, "0002");
            em.persist(origem);
            em.persist(destino);

            Cartao cartao = new Cartao();
            cartao.setConta(origem);
            cartao.setLastDigits("4242");
            cartao.setBrand("VISA");
            cartao.setExpiresAt(java.time.LocalDate.of(2030, 1, 31));
            em.persist(cartao);

            Dispositivo dispositivo = new Dispositivo();
            dispositivo.setFingerprint("fp-1");
            em.persist(dispositivo);

            UsoDispositivo uso = new UsoDispositivo();
            uso.setConta(origem);
            uso.setDispositivo(dispositivo);
            em.persist(uso);

            Estabelecimento loja = new Estabelecimento();
            loja.setName("Loja X");
            loja.setEndereco(endereco());
            em.persist(loja);

            Transacao t = new Transacao();
            t.setOrigem(origem);
            t.setDestino(destino);
            t.setCartao(cartao);
            t.setDispositivo(dispositivo);
            t.setEstabelecimento(loja);
            t.setAmount(new BigDecimal("5000.00"));
            t.setChannel("app");
            em.persist(t);

            RegraRisco regra = new RegraRisco();
            regra.setCode("VALOR_ALTO");
            regra.setDescription("Valor maior ou igual a R$ 5.000,00");
            regra.setWeight(30);
            em.persist(regra);

            DecisaoRisco decisao = new DecisaoRisco();
            decisao.setTransacao(t);
            decisao.setScore(30);
            decisao.setDecision(Decisao.APROVAR);
            decisao.getRegras().add(regra);
            em.persist(decisao);

            em.getTransaction().commit();
            transacaoId = t.getId();
        }

        try (EntityManager em = emf.createEntityManager()) {
            DecisaoRisco lida = em.find(DecisaoRisco.class, transacaoId);
            assertNotNull(lida);
            assertEquals(Decisao.APROVAR, lida.getDecision());
            assertEquals(1, lida.getRegras().size());
            assertEquals(0, new BigDecimal("5000.00").compareTo(lida.getTransacao().getAmount()));
            assertEquals("0001", lida.getTransacao().getOrigem().getNumber());
        }
    }

    private static Conta conta(Cliente cliente, String numero) {
        Conta c = new Conta();
        c.setCliente(cliente);
        c.setNumber(numero);
        return c;
    }
}
