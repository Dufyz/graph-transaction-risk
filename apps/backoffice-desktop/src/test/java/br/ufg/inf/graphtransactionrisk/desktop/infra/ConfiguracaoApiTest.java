package br.ufg.inf.graphtransactionrisk.desktop.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfiguracaoApiTest {

    @TempDir
    Path pasta;

    @Test
    void usaLocalhost8080QuandoNaoHaApiUrl() {
        assertEquals("http://localhost:8080", ConfiguracaoApi.carregar(Map.of(), pasta).urlBase());
    }

    @Test
    void leApiUrlDoEnvOuDoAmbienteSemBarraFinal() throws IOException {
        Files.writeString(pasta.resolve(".env"), "API_URL=http://api.local:8000/\n");

        assertEquals("http://api.local:8000", ConfiguracaoApi.carregar(Map.of(), pasta).urlBase());
        assertEquals("http://outra:1234",
                ConfiguracaoApi.carregar(Map.of("API_URL", "http://outra:1234"), pasta).urlBase());
    }
}
