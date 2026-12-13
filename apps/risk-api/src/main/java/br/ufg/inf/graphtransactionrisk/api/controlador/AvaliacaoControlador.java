package br.ufg.inf.graphtransactionrisk.api.controlador;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import br.ufg.inf.graphtransactionrisk.api.dto.AvaliacaoRequisicao;
import br.ufg.inf.graphtransactionrisk.api.dto.AvaliacaoResposta;
import br.ufg.inf.graphtransactionrisk.api.servico.AvaliacaoServico;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Avaliação de risco de transações. */
@RestController
@Tag(name = "Avaliação de risco", description = "Avalia uma transação com o motor de regras e grava a decisão")
@RequestMapping("/transactions")
public class AvaliacaoControlador {

    private final AvaliacaoServico servico;

    /**
     * Cria o controlador.
     *
     * @param servico serviço de avaliação
     */
    public AvaliacaoControlador(AvaliacaoServico servico) {
        this.servico = servico;
    }

    /**
     * Avalia a transação. O cabeçalho {@code Server-Timing} informa, em milissegundos, o tempo do motor
     * de regras ({@code motor}) e o da gravação da decisão ({@code gravacao}); o simulador de latência
     * usa esses valores para separar o tempo do servidor do tempo de rede e de HTTP.
     *
     * @param requisicao transação a avaliar
     * @return score, decisão e regras acionadas, com o cabeçalho {@code Server-Timing}
     */
    @Operation(summary = "Avalia o risco de uma transação",
            description = "Aplica as regras de risco sobre o grafo e devolve score, decisão e regras acionadas. "
                    + "Se a transação já existe no grafo, a decisão é gravada nela e publicada como "
                    + "transaction.decided para o integrador gravar no PostgreSQL. Se o tempo limite do motor "
                    + "estourar, a resposta vem com completa=false e a decisão REVISAR.")
    @ApiResponse(responseCode = "400", description = "Corpo inválido (campo obrigatório ausente ou valor não positivo)")
    @PostMapping("/evaluate")
    public ResponseEntity<AvaliacaoResposta> avaliar(@Valid @RequestBody AvaliacaoRequisicao requisicao) {
        AvaliacaoServico.AvaliacaoCronometrada resultado = servico.avaliarCronometrado(requisicao);
        return ResponseEntity.ok()
                .header("Server-Timing", serverTiming(resultado.motor(), resultado.gravacao()))
                .body(resultado.resposta());
    }

    /** Formata o cabeçalho {@code Server-Timing} em milissegundos com três casas. */
    static String serverTiming(Duration motor, Duration gravacao) {
        return String.format(Locale.ROOT, "motor;dur=%.3f, gravacao;dur=%.3f",
                motor.toNanos() / 1e6, gravacao.toNanos() / 1e6);
    }
}
