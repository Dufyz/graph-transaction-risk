package br.ufg.inf.graphtransactionrisk.desktop.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.RegraRisco;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CatalogoRegrasTest {

    private static EntityManagerFactory emf;

    @BeforeAll
    static void sobeBancoEmMemoria() {
        emf = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:catalogo;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.user", "sa",
                "jakarta.persistence.jdbc.password", "",
                "hibernate.hbm2ddl.auto", "create-drop"));
    }

    @AfterAll
    static void fecha() {
        emf.close();
    }

    @BeforeEach
    void limpar() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("delete from RegraRisco").executeUpdate();
            em.getTransaction().commit();
        }
    }

    private static List<RegraRisco> regras() {
        try (EntityManager em = emf.createEntityManager()) {
            return em.createQuery("select r from RegraRisco r order by r.code", RegraRisco.class).getResultList();
        }
    }

    @Test
    void bancoVazioRecebeAsCincoRegrasDoCatalogo() {
        CatalogoRegras.garantir(emf);

        List<RegraRisco> regras = regras();
        assertEquals(List.of("CICLO", "DISPOSITIVO_COMPARTILHADO", "DISPOSITIVO_NOVO", "VALOR_ALTO", "VELOCIDADE"),
                regras.stream().map(RegraRisco::getCode).toList());
        assertEquals(40, regras.get(0).getWeight());
        assertEquals(30, regras.get(3).getWeight());
    }

    @Test
    void chamarDeNovoNaoDuplicaENaoAlteraLinhasExistentes() {
        CatalogoRegras.garantir(emf);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("update RegraRisco r set r.weight = 99 where r.code = 'CICLO'").executeUpdate();
            em.getTransaction().commit();
        }

        CatalogoRegras.garantir(emf);

        List<RegraRisco> regras = regras();
        assertEquals(5, regras.size());
        assertEquals(99, regras.get(0).getWeight(), "peso alterado à mão é mantido");
    }

    @Test
    void completaSoOQueFalta() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            RegraRisco r = new RegraRisco();
            r.setCode("VALOR_ALTO");
            r.setDescription("já existia");
            r.setWeight(30);
            em.persist(r);
            em.getTransaction().commit();
        }

        CatalogoRegras.garantir(emf);

        assertEquals(5, regras().size());
    }
}
