package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PostgreSQL real (Testcontainers): aplica {@code db/schema-negocio.sql} e sobe o JPA com
 * {@code hbm2ddl.auto=validate}, confirmando que o script cria um banco que o desktop aceita sem
 * alterar nada. Sem Docker, o teste é ignorado.
 */
@Testcontainers(disabledWithoutDocker = true)
class EsquemaPostgresTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void scriptCriaUmEsquemaQueOJpaValidaEUsa() throws Exception {
        try (Connection conexao = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement st = conexao.createStatement()) {
            st.execute(Files.readString(EsquemaSqlTest.ARQUIVO));
        }

        EntityManagerFactory fabrica = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.url", POSTGRES.getJdbcUrl(),
                "jakarta.persistence.jdbc.user", POSTGRES.getUsername(),
                "jakarta.persistence.jdbc.password", POSTGRES.getPassword(),
                "hibernate.hbm2ddl.auto", "validate"));
        try (fabrica; EntityManager em = fabrica.createEntityManager()) {
            Endereco endereco = new Endereco();
            endereco.setStreet("Rua 10");
            endereco.setNumber("250");
            endereco.setCity("Goiânia");
            endereco.setState("GO");
            endereco.setZipCode("74000-000");
            Cliente cliente = new Cliente();
            cliente.setName("Maria");
            cliente.setDocument("12345678901");
            cliente.setEndereco(endereco);

            em.getTransaction().begin();
            em.persist(cliente);
            em.getTransaction().commit();
            em.clear();

            Cliente lido = em.find(Cliente.class, cliente.getId());
            assertNotNull(lido);
            assertEquals("Goiânia", lido.getEndereco().getCity());
        }
    }
}
