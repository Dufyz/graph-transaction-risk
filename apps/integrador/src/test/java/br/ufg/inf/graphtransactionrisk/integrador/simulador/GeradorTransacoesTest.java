package br.ufg.inf.graphtransactionrisk.integrador.simulador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.integrador.massa.DadosMassa;
import br.ufg.inf.graphtransactionrisk.integrador.massa.GeradorMassa;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class GeradorTransacoesTest {

    private static final Instant MOMENTO = Instant.parse("2026-12-06T12:00:00Z");

    private final DadosMassa dados = GeradorMassa.gerar(42, MOMENTO, 50, "sim");
    private final GeradorTransacoes gerador = new GeradorTransacoes(dados, MixTransacoes.PADRAO, 7);

    private final Map<UUID, UUID> dispositivoDe = new HashMap<>();
    private final Set<UUID> normais = ids(GeradorMassa.ANEL_NORMAIS);
    private final Set<UUID> todosDispositivos = dados.dispositivos().stream()
            .map(DadosMassa.Dispositivo::id).collect(Collectors.toSet());

    GeradorTransacoesTest() {
        dados.usos().forEach(u -> dispositivoDe.putIfAbsent(
                DadosMassa.idCanonico(u.contaChave()), DadosMassa.idCanonico(u.dispositivoChave())));
    }

    private Set<UUID> ids(String anel) {
        return dados.aneis().get(anel).stream().map(DadosMassa::idCanonico).collect(Collectors.toSet());
    }

    private List<TransacaoSimulada> varias(TipoTransacao tipo) {
        return java.util.stream.IntStream.range(0, 200).mapToObj(i -> gerador.gerar(tipo, MOMENTO)).toList();
    }

    @Test
    void normal_entre_contas_normais_diferentes_com_dispositivo_proprio_e_valor_baixo() {
        for (TransacaoSimulada t : varias(TipoTransacao.NORMAL)) {
            assertTrue(normais.contains(t.origemId()) && normais.contains(t.destinoId()));
            assertNotEquals(t.origemId(), t.destinoId());
            assertEquals(dispositivoDe.get(t.origemId()), t.dispositivoId());
            assertTrue(t.valor().compareTo(GeradorTransacoes.LIMITE_VALOR_ALTO) < 0);
            assertEquals(MOMENTO, t.momento());
        }
    }

    @Test
    void valor_alto_fica_acima_do_limite_da_regra() {
        varias(TipoTransacao.VALOR_ALTO).forEach(t -> {
            assertTrue(t.valor().compareTo(GeradorTransacoes.LIMITE_VALOR_ALTO) > 0, t.valor().toPlainString());
            assertEquals(2, t.valor().scale());
        });
    }

    @Test
    void ciclo_liga_contas_consecutivas_de_um_anel_de_ciclo() {
        Set<List<UUID>> pares = new HashSet<>();
        for (String nome : List.of(GeradorMassa.ANEL_CICLO_3, GeradorMassa.ANEL_CICLO_5)) {
            List<String> anel = dados.aneis().get(nome);
            for (int i = 0; i < anel.size(); i++) {
                pares.add(List.of(DadosMassa.idCanonico(anel.get(i)),
                        DadosMassa.idCanonico(anel.get((i + 1) % anel.size()))));
            }
        }
        varias(TipoTransacao.CICLO).forEach(t -> assertTrue(pares.contains(List.of(t.origemId(), t.destinoId()))));
    }

    @Test
    void dispositivo_compartilhado_usa_o_dispositivo_do_grupo() {
        Set<UUID> grupo = ids(GeradorMassa.ANEL_DISPOSITIVO_COMPARTILHADO);
        Set<UUID> dispositivosDoGrupo = grupo.stream().map(dispositivoDe::get).collect(Collectors.toSet());
        assertEquals(1, dispositivosDoGrupo.size());

        varias(TipoTransacao.DISPOSITIVO_COMPARTILHADO).forEach(t -> {
            assertTrue(grupo.contains(t.origemId()));
            assertTrue(dispositivosDoGrupo.contains(t.dispositivoId()));
            assertTrue(normais.contains(t.destinoId()));
        });
    }

    @Test
    void dispositivo_novo_e_de_outra_conta_e_nunca_foi_usado_pela_origem() {
        Map<UUID, Set<UUID>> usados = new HashMap<>();
        dados.usos().forEach(u -> usados.computeIfAbsent(DadosMassa.idCanonico(u.contaChave()), k -> new HashSet<>())
                .add(DadosMassa.idCanonico(u.dispositivoChave())));

        varias(TipoTransacao.DISPOSITIVO_NOVO).forEach(t -> {
            assertTrue(todosDispositivos.contains(t.dispositivoId()));
            assertTrue(!usados.get(t.origemId()).contains(t.dispositivoId()), "a origem já usava o dispositivo");
        });
    }

    @Test
    void proxima_segue_o_mix_e_gera_ids_unicos() {
        GeradorTransacoes soCiclo = new GeradorTransacoes(dados, MixTransacoes.deTexto("ciclo=1"), 1);
        List<TransacaoSimulada> lista = java.util.stream.IntStream.range(0, 100)
                .mapToObj(i -> soCiclo.proxima(MOMENTO)).toList();

        assertTrue(lista.stream().allMatch(t -> t.tipo() == TipoTransacao.CICLO));
        assertEquals(100, lista.stream().map(TransacaoSimulada::id).distinct().count());
    }
}
