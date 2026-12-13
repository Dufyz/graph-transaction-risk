package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import java.util.List;

/**
 * Eventos que falharam ({@code integracao.dead_letter}, docs/tratamento-falhas.md). Cada evento
 * que esgota o retry (ou é inválido) vira uma linha; o reprocessamento atualiza essa mesma linha.
 */
public interface RepositorioDeadLetter {

    /**
     * Grava uma dead letter nova.
     *
     * @param nova dados da dead letter
     * @return o {@code id} gerado
     */
    long registrar(DeadLetter.Nova nova);

    /**
     * Até {@code limite} dead letters {@link StatusDeadLetter#PENDENTE}, da mais antiga para a mais nova.
     *
     * @param limite quantidade máxima
     * @return as pendentes, da mais antiga para a mais nova
     */
    List<DeadLetter> pendentes(int limite);

    /**
     * Marca como {@link StatusDeadLetter#REPROCESSADO}.
     *
     * @param id id da dead letter
     */
    void marcarReprocessado(long id);

    /**
     * Registra mais um reprocesso que falhou: incrementa {@code reprocessos}, guarda o erro e passa
     * ao {@code status} indicado ({@code PENDENTE}, {@code INVALIDO} ou {@code ABANDONADO}).
     *
     * @param id     id da dead letter
     * @param status novo status
     * @param erro   descrição da falha deste reprocesso
     */
    void registrarFalhaReprocesso(long id, StatusDeadLetter status, String erro);
}
