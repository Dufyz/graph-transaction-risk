package br.ufg.inf.graphtransactionrisk.riskengine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * O motor padrão, com as cinco regras reais, reproduz a tabela de exemplos de docs/regras-risco.md
 * (seção 3). O grafo é simulado pelo {@link ConsultasGrafoFake}.
 */
class CatalogoRegrasTest {

    static Stream<Arguments> exemplosDoCatalogo() {
        return Stream.of(
                Arguments.of("", 0, Decisao.APROVAR),
                Arguments.of("VALOR_ALTO", 30, Decisao.APROVAR),
                Arguments.of("VALOR_ALTO DISPOSITIVO_NOVO", 50, Decisao.REVISAR),
                Arguments.of("CICLO", 40, Decisao.REVISAR),
                Arguments.of("DISPOSITIVO_COMPARTILHADO CICLO", 65, Decisao.REVISAR),
                Arguments.of("VALOR_ALTO CICLO", 70, Decisao.BLOQUEAR),
                Arguments.of("VELOCIDADE VALOR_ALTO DISPOSITIVO_NOVO", 75, Decisao.BLOQUEAR),
                Arguments.of("VELOCIDADE VALOR_ALTO DISPOSITIVO_NOVO DISPOSITIVO_COMPARTILHADO CICLO",
                        100, Decisao.BLOQUEAR));
    }

    @ParameterizedTest(name = "[{0}] -> {1} {2}")
    @MethodSource("exemplosDoCatalogo")
    void reproduzOsExemplosDoCatalogo(String disparadas, int score, Decisao decisao) {
        List<String> codigos = disparadas.isEmpty() ? List.of() : Arrays.asList(disparadas.split(" "));

        AvaliacaoRisco avaliacao = avaliarDisparando(Set.copyOf(codigos));

        assertEquals(score, avaliacao.score());
        assertEquals(decisao, avaliacao.decisao());
        assertEquals(codigos, avaliacao.regras());
        assertTrue(avaliacao.completa());
    }

    @ParameterizedTest
    @ValueSource(strings = {"VELOCIDADE", "VALOR_ALTO", "DISPOSITIVO_NOVO", "DISPOSITIVO_COMPARTILHADO", "CICLO"})
    void nenhumaRegraBloqueiaSozinha(String codigo) {
        AvaliacaoRisco avaliacao = avaliarDisparando(Set.of(codigo));

        assertEquals(List.of(codigo), avaliacao.regras());
        assertNotEquals(Decisao.BLOQUEAR, avaliacao.decisao());
    }

    /** Configura o grafo simulado e o valor para que disparem exatamente as regras indicadas. */
    private static AvaliacaoRisco avaliarDisparando(Set<String> codigos) {
        ConsultasGrafoFake grafo = new ConsultasGrafoFake();
        grafo.transacoesEnviadas = codigos.contains("VELOCIDADE") ? 5 : 0;
        grafo.primeiroUsoDispositivo = codigos.contains("DISPOSITIVO_NOVO")
                ? null
                : Transacoes.MOMENTO.minus(Duration.ofDays(30));
        grafo.outrasContasNoDispositivo = codigos.contains("DISPOSITIVO_COMPARTILHADO") ? 2 : 0;
        grafo.existeCaminho = codigos.contains("CICLO");
        String valor = codigos.contains("VALOR_ALTO") ? "5000.00" : "100.00";

        return MotorRisco.padrao(grafo).avaliar(Transacoes.comValor(valor));
    }
}
