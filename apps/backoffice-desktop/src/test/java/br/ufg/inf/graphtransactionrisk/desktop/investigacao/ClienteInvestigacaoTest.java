package br.ufg.inf.graphtransactionrisk.desktop.investigacao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClienteInvestigacaoTest {

    static final String DISPOSITIVOS = """
            [{"id":"d-1","fingerprint":"demo-dev-compartilhado-01","qtdContas":4,"contas":["a1","a2","a3","a4"]},
             {"id":"d-2","fingerprint":null,"qtdContas":2,"contas":["a4","a9"]}]""";

    @Test
    void leOsDispositivosCompartilhadosComOMinimoDeContas() throws Exception {
        try (ApiFalsa api = new ApiFalsa().responder("/investigation/shared-devices?minAccounts=3", 200, DISPOSITIVOS)) {
            List<DispositivoCompartilhado> lista = new ClienteInvestigacao(api.url()).dispositivosCompartilhados(3);

            assertEquals(2, lista.size());
            assertEquals("demo-dev-compartilhado-01", lista.get(0).identificador());
            assertEquals(4, lista.get(0).qtdContas());
            assertEquals(List.of("a1", "a2", "a3", "a4"), lista.get(0).contas());
            assertEquals("d-2", lista.get(1).identificador());
        }
    }

    @Test
    void leAsContasDeUmDispositivoCodificandoOIdentificador() throws Exception {
        try (ApiFalsa api = new ApiFalsa().responder("/investigation/shared-devices/dev%20com%20espa%C3%A7o/accounts", 200,
                "[{\"conta\":\"a1\",\"numero\":\"DEMO-0001\",\"titular\":\"Ana\"}]")) {
            List<ContaDoDispositivo> contas = new ClienteInvestigacao(api.url()).contasDoDispositivo("dev com espaço");

            assertEquals(List.of(new ContaDoDispositivo("a1", "DEMO-0001", "Ana")), contas);
        }
    }

    @Test
    void dispositivoSemContasDevolveListaVazia() throws Exception {
        try (ApiFalsa api = new ApiFalsa()) {
            assertTrue(new ClienteInvestigacao(api.url()).contasDoDispositivo("inexistente").isEmpty());
        }
    }

    @Test
    void erroDaApiViraFalhaComOStatus() throws Exception {
        try (ApiFalsa api = new ApiFalsa().responder("/investigation/shared-devices?minAccounts=2", 500, "{}")) {
            FalhaApiException erro = assertThrows(FalhaApiException.class,
                    () -> new ClienteInvestigacao(api.url()).dispositivosCompartilhados(2));

            assertTrue(erro.getMessage().contains("500"));
        }
    }

    @Test
    void apiForaDoArExplicaQueNaoConectou() {
        FalhaApiException erro = assertThrows(FalhaApiException.class,
                () -> new ClienteInvestigacao("http://127.0.0.1:9").dispositivosCompartilhados(2));

        assertTrue(erro.getMessage().contains("http://127.0.0.1:9"));
    }

    @Test
    void respostaQueNaoEhJsonViraFalha() throws Exception {
        try (ApiFalsa api = new ApiFalsa().responder("/investigation/shared-devices?minAccounts=2", 200, "<html>")) {
            assertThrows(FalhaApiException.class, () -> new ClienteInvestigacao(api.url()).dispositivosCompartilhados(2));
        }
    }
}
