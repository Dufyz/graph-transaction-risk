package br.ufg.inf.graphtransactionrisk.api.controlador;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import br.ufg.inf.graphtransactionrisk.api.dto.ContaDto.Resposta;
import br.ufg.inf.graphtransactionrisk.api.repositorio.ContaRepositorio;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta de contas (somente leitura). O cadastro é feito no desktop (PostgreSQL) e chega ao grafo
 * pelo integrador; a API só lê o grafo e grava decisões de risco.
 */
@RestController
@Tag(name = "Contas", description = "Consulta de contas do grafo (somente leitura)")
@RequestMapping("/accounts")
public class ContaControlador {

    private final ContaRepositorio contas;

    /**
     * Cria o controlador.
     *
     * @param contas repositório de contas
     */
    public ContaControlador(ContaRepositorio contas) {
        this.contas = contas;
    }

    /**
     * Lista paginada.
     *
     * @param pagina paginação (padrão 50 por página)
     * @return a página pedida
     */
    @Operation(summary = "Lista as contas", description = "Lista paginada (padrão 50 por página; use page, size e sort).")
    @GetMapping
    public List<Resposta> listar(@PageableDefault(size = 50) Pageable pagina) {
        return contas.findAll(pagina).map(Resposta::de).getContent();
    }

    /**
     * Busca pelo id.
     *
     * @param id id (UUID canônico)
     * @return o recurso; 404 se não existir
     */
    @Operation(summary = "Busca a conta pelo id")
    @ApiResponse(responseCode = "404", description = "A conta não encontrada")
    @GetMapping("/{id}")
    public Resposta buscar(@PathVariable String id) {
        return Resposta.de(contas.findById(id).orElseThrow(() -> Erros.naoEncontrado("Conta", id)));
    }
}
