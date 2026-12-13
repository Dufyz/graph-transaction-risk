package br.ufg.inf.graphtransactionrisk.desktop.infra;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Valores de configuração vindos do ambiente do processo ou do arquivo {@code .env}.
 *
 * <p>O ambiente tem prioridade e variável em branco é ignorada. O {@code .env} é procurado na pasta indicada e nas pastas acima dela; só o primeiro encontrado é lido.
 */
final class ArquivoEnv {

    private final Map<String, String> ambiente;
    private final Map<String, String> arquivo;

    private ArquivoEnv(Map<String, String> ambiente, Map<String, String> arquivo) {
        this.ambiente = ambiente;
        this.arquivo = arquivo;
    }

    /**
     * Lê o {@code .env}.
     *
     * @param ambiente variáveis de ambiente do processo
     * @param pasta pasta onde a busca pelo {@code .env} começa
     * @return configuração pronta para consulta
     * @throws IllegalStateException se o arquivo existir e não puder ser lido
     */
    static ArquivoEnv carregar(Map<String, String> ambiente, Path pasta) {
        return new ArquivoEnv(ambiente, ler(pasta));
    }

    /**
     * Busca um valor, primeiro no ambiente e depois no {@code .env}.
     *
     * @param chave nome da variável
     * @param padrao valor usado quando a variável não existe
     * @return o valor encontrado ou o padrão
     */
    String valor(String chave, String padrao) {
        String doAmbiente = ambiente.get(chave);
        if (doAmbiente != null && !doAmbiente.isBlank()) {
            return doAmbiente;
        }
        return arquivo.getOrDefault(chave, padrao);
    }

    private static Map<String, String> ler(Path inicio) {
        Map<String, String> valores = new HashMap<>();
        Path pasta = inicio;
        while (pasta != null) {
            Path env = pasta.resolve(".env");
            if (Files.isRegularFile(env)) {
                try {
                    List<String> linhas = Files.readAllLines(env);
                    for (String linha : linhas) {
                        String limpa = linha.strip();
                        int igual = limpa.indexOf('=');
                        if (!limpa.isEmpty() && !limpa.startsWith("#") && igual > 0) {
                            valores.put(limpa.substring(0, igual).strip(), limpa.substring(igual + 1).strip());
                        }
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("Não foi possível ler " + env, e);
                }
                return valores;
            }
            pasta = pasta.getParent();
        }
        return valores;
    }
}
