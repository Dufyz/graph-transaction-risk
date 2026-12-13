package br.ufg.inf.graphtransactionrisk.api.controlador;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import br.ufg.inf.graphtransactionrisk.api.dto.ClienteDto.Resposta;
import br.ufg.inf.graphtransactionrisk.api.repositorio.ClienteRepositorio;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta de clientes (somente leitura). O cadastro é feito no desktop (PostgreSQL) e chega ao grafo
 * pelo integrador; a API só lê o grafo e grava decisões de risco.
 */
@RestController
@Tag(name = "Clientes", description = "Consulta de clientes do grafo (somente leitura)")
@RequestMapping("/customers")
public class ClienteControlador {

    private final ClienteRepositorio clientes;

    /**
     * Cria o controlador.
     *
     * @param clientes repositório de clientes
     */
    public ClienteControlador(ClienteRepositorio clientes) {
        this.clientes = clientes;
    }

    /**
     * Lista paginada.
     *
     * @param pagina paginação (padrão 50 por página)
     * @return a página pedida
     */
    @Operation(summary = "Lista os clientes", description = "Lista paginada (padrão 50 por página; use page, size e sort).")
    @GetMapping
    public List<Resposta> listar(@PageableDefault(size = 50) Pageable pagina) {
        return clientes.findAll(pagina).map(Resposta::de).getContent();
    }

    /**
     * Busca pelo id.
     *
     * @param id id (UUID canônico)
     * @return o recurso; 404 se não existir
     */
    @Operation(summary = "Busca o cliente pelo id")
    @ApiResponse(responseCode = "404", description = "O cliente não encontrado")
    @GetMapping("/{id}")
    public Resposta buscar(@PathVariable String id) {
        return Resposta.de(clientes.findById(id).orElseThrow(() -> Erros.naoEncontrado("Cliente", id)));
    }
}
