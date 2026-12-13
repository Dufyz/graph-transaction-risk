package br.ufg.inf.graphtransactionrisk.api.controlador;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import br.ufg.inf.graphtransactionrisk.api.dto.TransacaoDto.Resposta;
import br.ufg.inf.graphtransactionrisk.api.repositorio.TransacaoRepositorio;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta de transações (somente leitura). O cadastro é feito no desktop (PostgreSQL) e chega ao grafo
 * pelo integrador; a API só lê o grafo e grava decisões de risco.
 */
@RestController
@Tag(name = "Transações", description = "Consulta de transações do grafo, com score e decisão quando já avaliadas (somente leitura)")
@RequestMapping("/transactions")
public class TransacaoControlador {

    private final TransacaoRepositorio transacoes;

    /**
     * Cria o controlador.
     *
     * @param transacoes repositório de transações
     */
    public TransacaoControlador(TransacaoRepositorio transacoes) {
        this.transacoes = transacoes;
    }

    /**
     * Lista paginada.
     *
     * @param pagina paginação (padrão 50 por página)
     * @return a página pedida
     */
    @Operation(summary = "Lista as transações", description = "Lista paginada (padrão 50 por página; use page, size e sort).")
    @GetMapping
    public List<Resposta> listar(@PageableDefault(size = 50) Pageable pagina) {
        return transacoes.findAll(pagina).map(Resposta::de).getContent();
    }

    /**
     * Busca pelo id.
     *
     * @param id id (UUID canônico)
     * @return o recurso; 404 se não existir
     */
    @Operation(summary = "Busca a transação pelo id")
    @ApiResponse(responseCode = "404", description = "A transação não encontrada")
    @GetMapping("/{id}")
    public Resposta buscar(@PathVariable String id) {
        return Resposta.de(transacoes.findById(id).orElseThrow(() -> Erros.naoEncontrado("Transação", id)));
    }
}
