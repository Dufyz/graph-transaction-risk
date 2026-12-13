package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

/**
 * Destino dos eventos gerados pelo desktop. Os eventos são publicados depois do commit no PostgreSQL.
 */
public interface PublicadorEventos {

    /**
     * Publica o evento.
     *
     * @param evento evento gerado pelo desktop
     */
    void publicar(EventoCrud evento);
}
