package br.ufg.inf.graphtransactionrisk.desktop.modelo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.Persistence;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Garante que {@code db/schema-negocio.sql} (usado pelos testes com Testcontainers do integrador)
 * corresponde ao mapeamento JPA. O DDL é gerado pelo Hibernate com o dialeto do PostgreSQL (sem
 * precisar de um PostgreSQL no ar) e comparado com o arquivo versionado.
 *
 * <p>Depois de mudar uma entidade, regenere o arquivo com
 * {@code mvn -pl apps/backoffice-desktop -am test -Dtest=EsquemaSqlTest -Dsurefire.failIfNoSpecifiedTests=false -Desquema.atualizar=true}.
 */
class EsquemaSqlTest {

    /** Caminho a partir da pasta do módulo, que é a pasta de trabalho dos testes no Maven. */
    static final Path ARQUIVO = Path.of("..", "..", "db", "schema-negocio.sql");

    private static final String CABECALHO = """
            -- Esquema de negócio do PostgreSQL, gerado pelo Hibernate a partir das entidades do desktop.
            -- Não edite à mão: regenere com
            --   mvn -pl apps/backoffice-desktop -am test -Dtest=EsquemaSqlTest -Dsurefire.failIfNoSpecifiedTests=false -Desquema.atualizar=true
            -- O EsquemaSqlTest falha se este arquivo e as entidades divergirem.

            """;

    @Test
    void arquivoDeEsquemaCorrespondeAsEntidades(@TempDir Path pasta) throws IOException {
        String gerado = CABECALHO + gerarDdl(pasta.resolve("create.sql"));

        if (Boolean.getBoolean("esquema.atualizar")) {
            Files.writeString(ARQUIVO, gerado);
        }

        assertTrue(Files.isRegularFile(ARQUIVO), "arquivo de esquema não encontrado: " + ARQUIVO.toAbsolutePath());
        assertEquals(gerado, Files.readString(ARQUIVO),
                "db/schema-negocio.sql está desatualizado; regenere com -Desquema.atualizar=true (ver JavaDoc)");
    }

    static String gerarDdl(Path destino) throws IOException {
        // O Hibernate abre uma conexão mesmo só gerando o script: um H2 vazio em memória basta, e o
        // dialeto explícito garante que o SQL saia no formato do PostgreSQL.
        Persistence.generateSchema("backoffice", Map.ofEntries(
                Map.entry("jakarta.persistence.jdbc.driver", "org.h2.Driver"),
                Map.entry("jakarta.persistence.jdbc.url", "jdbc:h2:mem:esquema"),
                Map.entry("jakarta.persistence.jdbc.user", "sa"),
                Map.entry("jakarta.persistence.jdbc.password", ""),
                Map.entry("hibernate.hbm2ddl.auto", "none"),
                Map.entry("jakarta.persistence.schema-generation.database.action", "none"),
                Map.entry("jakarta.persistence.schema-generation.scripts.action", "create"),
                Map.entry("jakarta.persistence.schema-generation.scripts.create-target", destino.toString()),
                Map.entry("hibernate.hbm2ddl.schema-generation.script.append", "false"),
                Map.entry("hibernate.hbm2ddl.delimiter", ";"),
                Map.entry("hibernate.format_sql", "true"),
                Map.entry("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect"),
                Map.entry("hibernate.boot.allow_jdbc_metadata_access", "false")));
        return Files.readString(destino).replace("\r\n", "\n");
    }
}
