package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import br.ufg.inf.graphtransactionrisk.integrador.falhas.SemRetry;
import java.sql.SQLException;

/**
 * O PostgreSQL recusou a escrita por uma restrição de integridade (SQLState da classe {@code 23}):
 * {@code document}, {@code number} ou {@code fingerprint} duplicados, chave estrangeira violada
 * (por exemplo, excluir um cliente que ainda tem contas) etc.
 *
 * <p>Repetir em seguida não muda o resultado, então a rota não faz retry ({@link SemRetry}); o evento
 * vai direto para a dead-letter como {@code PENDENTE}, e o reprocessador ainda o tenta algumas vezes
 * (o conflito pode ser desfeito por outra edição) antes de marcá-lo {@code ABANDONADO}.
 */
public class RestricaoNegocioException extends NegocioException implements SemRetry {

    /**
     * Violação de restrição relatada pelo driver JDBC.
     *
     * @param mensagem descrição da escrita recusada
     * @param causa    a exceção do PostgreSQL, com o SQLState da classe {@code 23}
     */
    public RestricaoNegocioException(String mensagem, SQLException causa) {
        super(mensagem, causa);
    }

    /**
     * SQLState da violação (ex.: {@code 23505} unicidade, {@code 23503} chave estrangeira).
     *
     * @return o SQLState da {@link SQLException} de origem
     */
    public String sqlState() {
        return ((SQLException) getCause()).getSQLState();
    }
}
