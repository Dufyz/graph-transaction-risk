package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Dublês do tratamento de falhas para os testes de rota: configuração sem espera, repositório da
 * dead-letter em memória e publicador de {@code spd.dlq} que só guarda os envelopes.
 */
public final class FalhasParaTeste {

    /** 3 retentativas (como o padrão), sem espera entre elas. */
    public static final ConfiguracaoFalhas SEM_ATRASO = semAtraso(3);

    public final RepositorioDeadLetterEmMemoria repositorio = new RepositorioDeadLetterEmMemoria();
    public final List<String> publicados = new CopyOnWriteArrayList<>();
    private volatile RuntimeException falhaPublicacao;

    public static ConfiguracaoFalhas semAtraso(int retryMax) {
        return new ConfiguracaoFalhas(retryMax, 0, 2.0, 0, 30, 10);
    }

    /** Faz as publicações seguintes lançarem {@code falha} ({@code null} volta ao normal). */
    public void falharPublicacaoCom(RuntimeException falha) {
        this.falhaPublicacao = falha;
    }

    public PublicadorDlq publicador() {
        return json -> {
            RuntimeException falha = falhaPublicacao;
            if (falha != null) {
                throw falha;
            }
            publicados.add(json);
        };
    }

    public EncaminhadorDlq encaminhador() {
        return new EncaminhadorDlq(repositorio, publicador());
    }
}
