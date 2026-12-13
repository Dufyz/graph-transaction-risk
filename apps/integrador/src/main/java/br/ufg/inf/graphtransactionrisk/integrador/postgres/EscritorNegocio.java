package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import java.util.Objects;

/**
 * Aplica no esquema de negócio do PostgreSQL as escritas vindas da API ({@code spd.neo.events}),
 * com as regras de docs/sincronizacao-api-postgres.md: UUID não mapeado → {@code INSERT} e linha
 * nova em {@code integracao.id_mapping}; UUID mapeado → {@code UPDATE}/{@code DELETE} só se o evento
 * for mais recente que {@code last_occurred_at}; tudo numa transação. Decisão de risco
 * ({@code RiskDecision}): upsert por transação, só se {@code evaluated_at} for mais recente que o
 * gravado, com as regras regravadas na mesma transação.
 *
 * <p>Falhas: pai não sincronizado (inclusive a transação de uma decisão) →
 * {@link EntidadeNaoSincronizadaException} (transitória, retry e DLQ {@code PENDENTE}); violação de
 * restrição do PostgreSQL → {@link RestricaoNegocioException} (sem retry); regra de risco fora do
 * catálogo → {@link RegraDesconhecidaException} (sem retry); dado incompatível com o mapeamento
 * (UUID de outra entidade) →
 * {@code DadoInvalidoException}; demais falhas de acesso → {@link NegocioException}.
 */
public interface EscritorNegocio {

    /**
     * Aplica a escrita. Nada fica gravado se lançar exceção.
     *
     * @param escrita escrita descrita pelo tradutor da API
     * @return se foi aplicada ou descartada, e o {@code pg_id} da entidade
     * @throws EntidadeNaoSincronizadaException se a escrita depende de entidade ainda não sincronizada
     * @throws RestricaoNegocioException        se o PostgreSQL recusar por restrição de integridade
     * @throws RegraDesconhecidaException       se a decisão de risco citar regra fora do catálogo
     * @throws NegocioException                 em outras falhas de acesso ao banco
     */
    Resultado aplicar(EscritaNegocio escrita);

    /**
     * Resultado de {@link #aplicar}.
     *
     * @param resultado {@code APLICADO} ou {@code OBSOLETO} (evento mais antigo que o último aplicado,
     *                  decisão de risco não mais recente que a gravada, duplicata lógica ou nada a
     *                  excluir)
     * @param pgId      ID da linha da entidade no PostgreSQL, quando ela está mapeada; {@code null} em
     *                  {@code AccountDevice}, em {@code RiskDecision} (sem linha própria em
     *                  {@code id_mapping} nem nó no Neo4j) e em exclusão de entidade nunca sincronizada
     */
    record Resultado(ResultadoAplicacao resultado, Long pgId) {
        /**
         * Exige o resultado.
         *
         * @throws NullPointerException se {@code resultado} for nulo
         */
        public Resultado {
            Objects.requireNonNull(resultado, "resultado");
        }
    }
}
