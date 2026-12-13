package br.ufg.inf.graphtransactionrisk.api.controlador;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.Ciclo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaDoDispositivo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaLaranja;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.DispositivoCompartilhado;
import br.ufg.inf.graphtransactionrisk.api.servico.ConsultaDemoradaException;
import br.ufg.inf.graphtransactionrisk.api.servico.InvestigacaoServico;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InvestigacaoControlador.class)
class InvestigacaoControladorTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private InvestigacaoServico servico;

    @Test
    void dispositivosCompartilhadosUsaPadraoDeDuasContas() throws Exception {
        when(servico.dispositivosCompartilhados(2))
                .thenReturn(List.of(new DispositivoCompartilhado("d1", "fp-1", 3, List.of("a", "b", "c"))));

        mvc.perform(get("/investigation/shared-devices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fingerprint").value("fp-1"))
                .andExpect(jsonPath("$[0].qtdContas").value(3));
    }

    @Test
    void rejeitaMinAccountsAbaixoDeDois() throws Exception {
        mvc.perform(get("/investigation/shared-devices?minAccounts=1")).andExpect(status().isBadRequest());
        verifyNoInteractions(servico);
    }

    @Test
    void contasDoDispositivoInexistenteDa404() throws Exception {
        when(servico.contasDoDispositivo("x")).thenReturn(List.of());
        mvc.perform(get("/investigation/shared-devices/x/accounts")).andExpect(status().isNotFound());

        when(servico.contasDoDispositivo("fp-1")).thenReturn(List.of(new ContaDoDispositivo("a", "1", "Ana")));
        mvc.perform(get("/investigation/shared-devices/fp-1/accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].titular").value("Ana"));
    }

    @Test
    void ciclosUsaPadroesTresACinco() throws Exception {
        when(servico.ciclos(any(Instant.class), eq(3), eq(5), eq(50)))
                .thenReturn(List.of(new Ciclo(List.of("a", "b", "a"), 2, 100.0)));

        mvc.perform(get("/investigation/cycles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].contas[0]").value("a"))
                .andExpect(jsonPath("$[0].qtdTransferencias").value(2));
    }

    @Test
    void ciclosAceitaParametrosEJanela() throws Exception {
        Instant desde = Instant.parse("2026-12-01T00:00:00Z");
        when(servico.ciclos(desde, 4, 5, 10)).thenReturn(List.of());

        mvc.perform(get("/investigation/cycles?since=2026-12-01T00:00:00Z&minTransfers=4&maxTransfers=5&limit=10"))
                .andExpect(status().isOk());
        verify(servico).ciclos(desde, 4, 5, 10);
    }

    @Test
    void ciclosRejeitaLimitesInvalidos() throws Exception {
        mvc.perform(get("/investigation/cycles?minTransfers=1")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/cycles?minTransfers=5&maxTransfers=4")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/cycles?maxTransfers=7")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/cycles?limit=0")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/cycles?limit=1000")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/cycles?since=ontem")).andExpect(status().isBadRequest());
        verifyNoInteractions(servico);
    }

    @Test
    void ciclosDemoradosRespondem503() throws Exception {
        when(servico.ciclos(any(Instant.class), anyInt(), anyInt(), anyInt()))
                .thenThrow(new ConsultaDemoradaException("tempo esgotado", null));

        mvc.perform(get("/investigation/cycles")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void contasLaranjaUsaPadroes() throws Exception {
        when(servico.contasLaranja(any(Instant.class), eq(5L), eq(0.8)))
                .thenReturn(List.of(new ContaLaranja("m", 6, 11750.0, 10800.0, 0.919)));

        mvc.perform(get("/investigation/mule-accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].conta").value("m"))
                .andExpect(jsonPath("$[0].qtdOrigens").value(6));
    }

    @Test
    void contasLaranjaRejeitaParametrosInvalidos() throws Exception {
        mvc.perform(get("/investigation/mule-accounts?minOrigins=0")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/mule-accounts?transferRatio=0")).andExpect(status().isBadRequest());
        mvc.perform(get("/investigation/mule-accounts?transferRatio=1.5")).andExpect(status().isBadRequest());
        verifyNoInteractions(servico);
    }
}
