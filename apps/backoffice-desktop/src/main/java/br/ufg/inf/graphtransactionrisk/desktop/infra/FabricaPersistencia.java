package br.ufg.inf.graphtransactionrisk.desktop.infra;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.util.Map;

/**
 * Cria a fábrica JPA do desktop a partir da configuração do banco. As tabelas são criadas ou atualizadas pelo Hibernate ({@code hbm2ddl.auto=update}) e garante o catálogo de regras de risco ({@link CatalogoRegras}).
 */
public final class FabricaPersistencia {

    private FabricaPersistencia() {
    }

    /**
     * Abre a unidade de persistência {@code backoffice} com a conexão informada.
     *
     * @param configuracao dados de conexão com o PostgreSQL
     * @return fábrica de {@code EntityManager}; quem chama deve fechá-la
     */
    public static EntityManagerFactory criar(ConfiguracaoBanco configuracao) {
        EntityManagerFactory fabrica = Persistence.createEntityManagerFactory("backoffice", Map.of(
                "jakarta.persistence.jdbc.url", configuracao.url(),
                "jakarta.persistence.jdbc.user", configuracao.usuario(),
                "jakarta.persistence.jdbc.password", configuracao.senha()));
        CatalogoRegras.garantir(fabrica);
        return fabrica;
    }
}
