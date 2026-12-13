package br.ufg.inf.graphtransactionrisk.api.controlador;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.Ciclo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaDoDispositivo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaLaranja;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.DispositivoCompartilhado;
import br.ufg.inf.graphtransactionrisk.api.servico.ConsultaDemoradaException;
import br.ufg.inf.graphtransactionrisk.api.servico.InvestigacaoServico;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Endpoints de investigação de fraude para o analista (somente leitura). */
@RestController
@Tag(name = "Investigação", description = "Consultas no grafo para investigar fraude (somente leitura)")
@RequestMapping("/investigation")
public class InvestigacaoControlador {

    private static final Duration JANELA_PADRAO = Duration.ofDays(7);
    private static final int LIMITE_MAXIMO = 200;

    private final InvestigacaoServico servico;

    /**
     * Cria o controlador.
     *
     * @param servico serviço de consultas de investigação
     */
    public InvestigacaoControlador(InvestigacaoServico servico) {
        this.servico = servico;
    }

    /**
     * Dispositivos usados por {@code minAccounts} ou mais contas.
     *
     * @param minContas número mínimo de contas por dispositivo (no mínimo 2)
     * @return os dispositivos, do mais compartilhado ao menos
     */
    @Operation(summary = "Dispositivos compartilhados por várias contas")
    @ApiResponse(responseCode = "400", description = "minAccounts menor que 2")
    @GetMapping("/shared-devices")
    public List<DispositivoCompartilhado> dispositivosCompartilhados(
            @Parameter(description = "Número mínimo de contas que usam o dispositivo")
            @RequestParam(name = "minAccounts", defaultValue = "2") long minContas) {
        if (minContas < 2) {
            throw Erros.requisicaoInvalida("minAccounts deve ser no mínimo 2");
        }
        return servico.dispositivosCompartilhados(minContas);
    }

    /**
     * Contas (e titulares) ligadas a um dispositivo suspeito, identificado pelo {@code id} ou pelo
     * fingerprint (dispositivos "esboço" do integrador só têm {@code id}).
     *
     * @param dispositivo id ou fingerprint do dispositivo
     * @return as contas; 404 se não houver nenhuma
     */
    @Operation(summary = "Contas e titulares de um dispositivo")
    @ApiResponse(responseCode = "404", description = "Dispositivo sem contas ou inexistente")
    @GetMapping("/shared-devices/{dispositivo}/accounts")
    public List<ContaDoDispositivo> contasDoDispositivo(
            @Parameter(description = "Id ou fingerprint do dispositivo") @PathVariable String dispositivo) {
        List<ContaDoDispositivo> contas = servico.contasDoDispositivo(dispositivo);
        if (contas.isEmpty()) {
            throw Erros.naoEncontrado("Dispositivo", dispositivo);
        }
        return contas;
    }

    /**
     * Ciclos de transferência desde {@code since} (padrão: 7 dias atrás), de {@code minTransfers} a
     * {@code maxTransfers} transferências (padrão 3 a 5). O custo cresce muito com {@code maxTransfers}: a
     * consulta é interrompida após o tempo máximo configurado e responde 503; nesse caso reduza
     * {@code maxTransfers} ou use um {@code since} mais recente.
     *
     * @param desde  início da janela; padrão 7 dias atrás
     * @param min    mínimo de transferências do ciclo
     * @param max    máximo de transferências do ciclo
     * @param limite máximo de ciclos devolvidos
     * @return os ciclos, do maior valor ao menor
     */
    @Operation(summary = "Ciclos de transferência entre contas")
    @ApiResponse(responseCode = "400", description = "Parâmetros fora dos limites")
    @ApiResponse(responseCode = "503", description = "A consulta excedeu o tempo máximo")
    @GetMapping("/cycles")
    public List<Ciclo> ciclos(
            @Parameter(description = "Início da janela (ISO-8601); padrão: 7 dias atrás")
            @RequestParam(name = "since", required = false) Instant desde,
            @Parameter(description = "Mínimo de transferências no ciclo (>= 2)")
            @RequestParam(name = "minTransfers", defaultValue = "3") int min,
            @Parameter(description = "Máximo de transferências no ciclo (até 6)")
            @RequestParam(name = "maxTransfers", defaultValue = "5") int max,
            @Parameter(description = "Máximo de ciclos devolvidos (1 a 200)")
            @RequestParam(name = "limit", defaultValue = "50") int limite) {
        if (min < 2 || max < min || max > InvestigacaoServico.MAX_TRANSFERENCIAS) {
            throw Erros.requisicaoInvalida("use 2 <= minTransfers <= maxTransfers <= "
                    + InvestigacaoServico.MAX_TRANSFERENCIAS);
        }
        if (limite < 1 || limite > LIMITE_MAXIMO) {
            throw Erros.requisicaoInvalida("limit deve estar entre 1 e " + LIMITE_MAXIMO);
        }
        try {
            return servico.ciclos(desde == null ? janelaPadrao() : desde, min, max, limite);
        } catch (ConsultaDemoradaException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "A consulta excedeu o tempo máximo; reduza maxTransfers ou use um since mais recente", e);
        }
    }

    /**
     * Contas-laranja (fan-in e fan-out): recebem de pelo menos {@code minOrigins} origens e repassam pelo
     * menos {@code transferRatio} do que recebem. Resultado ordenado pelo número de origens.
     *
     * @param desde      início da janela; padrão 7 dias atrás
     * @param minOrigens mínimo de origens distintas
     * @param razao      fração mínima repassada (de 0, exclusivo, a 1)
     * @return as contas suspeitas
     */
    @Operation(summary = "Contas-laranja (muitas origens, repasse quase total)")
    @ApiResponse(responseCode = "400", description = "Parâmetros fora dos limites")
    @GetMapping("/mule-accounts")
    public List<ContaLaranja> contasLaranja(
            @Parameter(description = "Início da janela (ISO-8601); padrão: 7 dias atrás")
            @RequestParam(name = "since", required = false) Instant desde,
            @Parameter(description = "Mínimo de origens distintas que enviam para a conta")
            @RequestParam(name = "minOrigins", defaultValue = "5") long minOrigens,
            @Parameter(description = "Fração mínima do recebido que a conta repassa (0 a 1)")
            @RequestParam(name = "transferRatio", defaultValue = "0.8") double razao) {
        if (minOrigens < 1) {
            throw Erros.requisicaoInvalida("minOrigins deve ser no mínimo 1");
        }
        if (razao <= 0 || razao > 1) {
            throw Erros.requisicaoInvalida("transferRatio deve estar entre 0 (exclusivo) e 1");
        }
        return servico.contasLaranja(desde == null ? janelaPadrao() : desde, minOrigens, razao);
    }

    private static Instant janelaPadrao() {
        return Instant.now().minus(JANELA_PADRAO);
    }
}
