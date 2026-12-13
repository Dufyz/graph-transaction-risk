package br.ufg.inf.graphtransactionrisk.api.controlador;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class Erros {

    private Erros() { }

    static ResponseStatusException naoEncontrado(String recurso, String id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, recurso + " não encontrado: " + id);
    }

    static ResponseStatusException requisicaoInvalida(String mensagem) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, mensagem);
    }
}
