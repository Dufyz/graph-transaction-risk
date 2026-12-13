package br.ufg.inf.graphtransactionrisk.integrador.traducao;

import br.ufg.inf.graphtransactionrisk.common.evento.CrudOperation;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio;
import java.util.Set;

/**
 * Message Translator de uma entidade no sentido API → PostgreSQL ({@code spd.neo.events}), em dois
 * passos: evento da API → objeto canônico ({@link #paraCanonico}) e objeto canônico → descrição da
 * escrita de negócio ({@link #paraPostgres}). Paralelo ao {@link Tradutor} do desktop.
 *
 * <p>Tradutores da API são puros: não acessam banco nenhum. As chaves estrangeiras ficam em UUID
 * ({@link EscritaNegocio.Referencia}); quem as resolve para {@code pg_id} e executa o SQL é o
 * {@code EscritorNegocio}. Dados ausentes ou inválidos geram {@link DadoInvalidoException}.
 *
 * <p>Formato assumido: os campos de {@code payload.data} têm os mesmos nomes do desktop,
 * com as chaves estrangeiras em UUID ({@code …Id} em vez de {@code …PgId}); o UUID da entidade vem
 * em {@code payload.canonicalId}.
 *
 * @param <T> entidade canônica
 */
public interface TradutorApi<T> {

    /**
     * {@code entityType} do envelope tratado por este tradutor (ex.: {@code Customer}).
     *
     * @return o nome canônico da entidade
     */
    String entityType();

    /**
     * {@code eventType} aceitos (ex.: {@code customer.created}).
     *
     * @return os tipos de evento; a rota trata os demais como evento inválido
     */
    Set<String> eventTypes();

    /**
     * Passo 1: evento da API → entidade canônica e ação.
     *
     * @param evento evento com {@code source} {@code api}
     * @return a entidade canônica, a ação e o {@code occurredAt}
     * @throws DadoInvalidoException se o evento não for da API, não for deste tradutor ou tiver
     *                               campo ausente ou inválido
     */
    TraducaoApi<T> paraCanonico(CrudOperation evento);

    /**
     * Passo 2: entidade canônica → escrita no esquema de negócio.
     *
     * @param traducao resultado do passo 1
     * @return a escrita, com as chaves estrangeiras ainda em UUID
     */
    EscritaNegocio paraPostgres(TraducaoApi<T> traducao);

    /**
     * Os dois passos de uma vez.
     *
     * @param evento evento com {@code source} {@code api}
     * @return a escrita no esquema de negócio
     */
    default EscritaNegocio traduzir(CrudOperation evento) {
        return paraPostgres(paraCanonico(evento));
    }
}
