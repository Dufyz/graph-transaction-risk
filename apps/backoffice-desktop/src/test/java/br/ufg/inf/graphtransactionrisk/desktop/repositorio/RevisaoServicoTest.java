package br.ufg.inf.graphtransactionrisk.desktop.repositorio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.ufg.inf.graphtransactionrisk.desktop.modelo.Decisao;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.DecisaoRisco;
import br.ufg.inf.graphtransactionrisk.desktop.modelo.RegraRisco;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RevisaoServicoTest {

    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");

    private final List<EventoCrud> eventos = new ArrayList<>();
    private EntityManagerFactory fabrica;
    private RevisaoServico servico;

    @BeforeEach
    void preparar() {
        fabrica = MassaRevisao.bancoEmMemoria("revisao");
        servico = new RevisaoServico(fabrica, eventos::add);
    }

    @AfterEach
    void fechar() {
        fabrica.close();
    }

    @Test
    void listaSoAsDecisoesRevisarDaMaisAntigaParaAMaisNovaComTudoCarregado() {
        Long segunda = MassaRevisao.decisao(fabrica, "b", Decisao.REVISAR, 55, T1.plusSeconds(60), "VALOR_ALTO");
        MassaRevisao.decisao(fabrica, "c", Decisao.APROVAR, 10, T1);
        MassaRevisao.decisao(fabrica, "d", Decisao.BLOQUEAR, 90, T1);
        Long primeira = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1, "CICLO", "DISPOSITIVO");

        List<DecisaoRisco> pendentes = servico.listarPendentes();

        assertEquals(List.of(primeira, segunda), pendentes.stream().map(DecisaoRisco::getId).toList());
        DecisaoRisco d = pendentes.get(0);
        assertEquals("a-o", d.getTransacao().getOrigem().getNumber());
        assertEquals("a-d", d.getTransacao().getDestino().getNumber());
        assertEquals(Set.of("a-CICLO", "a-DISPOSITIVO"),
                d.getRegras().stream().map(RegraRisco::getCode).collect(Collectors.toSet()));
    }

    @Test
    void aprovarGravaADecisaoEPublicaOEventoDoAnalista() {
        Long id = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1);

        EventoCrud evento = servico.decidir(id, Decisao.APROVAR);

        assertEquals(Decisao.APROVAR, MassaRevisao.decisaoGravada(fabrica, id));
        assertEquals(List.of(evento), eventos);
        assertEquals("transaction.reviewed", evento.tipoEvento());
        assertEquals("RiskDecision", evento.entidade());
        assertEquals(id, evento.pgId());
        assertEquals("APROVAR", evento.dados().get("decision"));
        Instant revisadaEm = Instant.parse((String) evento.dados().get("reviewedAt"));
        assertTrue(!revisadaEm.isBefore(evento.occurredAt().minusSeconds(1)));
        assertTrue(servico.listarPendentes().isEmpty());
    }

    @Test
    void bloquearTiraATransacaoDaFila() {
        Long id = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1);
        Long outra = MassaRevisao.decisao(fabrica, "b", Decisao.REVISAR, 50, T1.plusSeconds(1));

        servico.decidir(id, Decisao.BLOQUEAR);

        assertEquals(Decisao.BLOQUEAR, MassaRevisao.decisaoGravada(fabrica, id));
        assertEquals("BLOQUEAR", eventos.get(0).dados().get("decision"));
        assertEquals(List.of(outra), servico.listarPendentes().stream().map(DecisaoRisco::getId).toList());
    }

    @Test
    void transacaoJaRevisadaNaoMudaENaoPublica() {
        Long id = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1);
        servico.decidir(id, Decisao.APROVAR);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> servico.decidir(id, Decisao.BLOQUEAR));

        assertTrue(e.getMessage().contains("já foi revisada"), e.getMessage());
        assertEquals(Decisao.APROVAR, MassaRevisao.decisaoGravada(fabrica, id));
        assertEquals(1, eventos.size());
    }

    @Test
    void analistaNaoPodeDevolverParaRevisar() {
        Long id = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1);

        assertThrows(IllegalArgumentException.class, () -> servico.decidir(id, Decisao.REVISAR));
        assertThrows(IllegalArgumentException.class, () -> servico.decidir(id, null));
        assertTrue(eventos.isEmpty());
    }

    @Test
    void transacaoSemDecisaoEhRecusada() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> servico.decidir(999L, Decisao.APROVAR));
        assertTrue(e.getMessage().contains("999"), e.getMessage());
        assertTrue(eventos.isEmpty());
    }

    @Test
    void falhaAoPublicarNaoDesfazADecisao() {
        Long id = MassaRevisao.decisao(fabrica, "a", Decisao.REVISAR, 45, T1);
        RevisaoServico semRedis = new RevisaoServico(fabrica, evento -> {
            throw new IllegalStateException("Redis fora do ar");
        });

        semRedis.decidir(id, Decisao.BLOQUEAR);

        assertEquals(Decisao.BLOQUEAR, MassaRevisao.decisaoGravada(fabrica, id));
    }
}
