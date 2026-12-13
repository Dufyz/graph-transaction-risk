package br.ufg.inf.graphtransactionrisk.desktop.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfiguracaoBancoTest {

    @TempDir
    Path pasta;

    @Test
    void usaValoresPadraoQuandoSoASenhaEstaDefinida() {
        ConfiguracaoBanco config = ConfiguracaoBanco.carregar(Map.of("POSTGRES_PASSWORD", "segredo"), pasta);

        assertEquals("localhost", config.host());
        assertEquals("5432", config.porta());
        assertEquals("risco", config.banco());
        assertEquals("risco", config.usuario());
        assertEquals("segredo", config.senha());
        assertEquals("jdbc:postgresql://localhost:5432/risco", config.url());
    }

    @Test
    void leOArquivoEnvIgnorandoComentariosELinhasVazias() throws IOException {
        Files.writeString(pasta.resolve(".env"), String.join("\n",
                "# comentário",
                "",
                "POSTGRES_PASSWORD = do-arquivo",
                "POSTGRES_PORT=6543",
                "POSTGRES_DB=outro",
                "linha-sem-igual"));

        ConfiguracaoBanco config = ConfiguracaoBanco.carregar(Map.of(), pasta);

        assertEquals("do-arquivo", config.senha());
        assertEquals("jdbc:postgresql://localhost:6543/outro", config.url());
    }

    @Test
    void variavelDeAmbienteTemPrioridadeSobreOArquivo() throws IOException {
        Files.writeString(pasta.resolve(".env"), "POSTGRES_PASSWORD=do-arquivo\nPOSTGRES_USER=arquivo\n");

        ConfiguracaoBanco config = ConfiguracaoBanco.carregar(
                Map.of("POSTGRES_PASSWORD", "do-ambiente", "POSTGRES_HOST", "db.local"), pasta);

        assertEquals("do-ambiente", config.senha());
        assertEquals("db.local", config.host());
        assertEquals("arquivo", config.usuario());
    }

    @Test
    void procuraOEnvNasPastasAcima() throws IOException {
        Files.writeString(pasta.resolve(".env"), "POSTGRES_PASSWORD=da-raiz\n");
        Path filha = Files.createDirectories(pasta.resolve("modulo/sub"));

        assertEquals("da-raiz", ConfiguracaoBanco.carregar(Map.of(), filha).senha());
    }

    @Test
    void ignoraVariavelDeAmbienteEmBranco() throws IOException {
        Files.writeString(pasta.resolve(".env"), "POSTGRES_PASSWORD=do-arquivo\n");

        assertEquals("do-arquivo", ConfiguracaoBanco.carregar(Map.of("POSTGRES_PASSWORD", "  "), pasta).senha());
    }

    @Test
    void falhaComMensagemClaraQuandoNaoHaSenha() {
        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> ConfiguracaoBanco.carregar(Map.of(), pasta));

        assertEquals(true, erro.getMessage().contains("POSTGRES_PASSWORD"));
    }
}
