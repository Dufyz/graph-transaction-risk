package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@link EscritorNegocio} fake para testes de rota, com as mesmas regras do JDBC: mapeamento por UUID
 * com {@code last_occurred_at}, pai sem mapeamento → {@link EntidadeNaoSincronizadaException},
 * transação já mapeada é duplicata lógica, {@code AccountDevice} sem controle de ordem. As "linhas"
 * ficam em mapas por entidade. Pode ser configurado para falhar.
 *
 * <p>{@code RiskDecision}: transação sem mapeamento → {@link EntidadeNaoSincronizadaException};
 * upsert por {@code pg_id} da transação só se {@code evaluated_at} for mais recente; códigos fora do
 * catálogo ({@link #cadastrarRegras}) → {@link RegraDesconhecidaException} sem gravar nada;
 * {@code TEMPO_ESGOTADO} ignorado na ligação. Sem linha em {@code id_mapping} e com {@code pgId}
 * nulo no resultado, como no JDBC.
 */
public class EscritorNegocioEmMemoria implements EscritorNegocio {

    /** Linha de {@code id_mapping}. */
    public record Mapeamento(String entityType, long pgId, Instant lastOccurredAt) {
    }

    private final Map<UUID, Mapeamento> mapeamentos = new HashMap<>();
    private final Map<String, Map<Long, Map<String, Object>>> linhas = new HashMap<>();
    private final Map<List<Long>, Map<String, Object>> vinculos = new LinkedHashMap<>();
    private final Map<Long, Map<String, Object>> decisoes = new LinkedHashMap<>();
    private final Map<Long, List<String>> regrasDaDecisao = new LinkedHashMap<>();
    private final Set<String> catalogo = new HashSet<>();
    private final List<EscritaNegocio> recebidas = new ArrayList<>();
    private long proximoId = 100;
    private RuntimeException falha;
    private int falhasRestantes;

    /** As próximas {@code vezes} chamadas lançam {@code erro} antes de gravar qualquer coisa. */
    public synchronized void falharCom(RuntimeException erro, int vezes) {
        this.falha = erro;
        this.falhasRestantes = vezes;
    }

    /** Cadastra códigos no "catálogo" ({@code risk_rule}). */
    public synchronized void cadastrarRegras(String... codigos) {
        catalogo.addAll(List.of(codigos));
    }

    @Override
    public synchronized Resultado aplicar(EscritaNegocio e) {
        recebidas.add(e);
        if (falhasRestantes > 0) {
            falhasRestantes--;
            throw falha;
        }
        if (EscritaNegocio.RISK_DECISION.equals(e.entityType())) {
            return aplicarDecisao(e);
        }
        if (EscritaNegocio.ACCOUNT_DEVICE.equals(e.entityType())) {
            List<Long> chave = List.of(pai(e, "account_id"), pai(e, "device_id"));
            if (e.acao() == Acao.EXCLUIR) {
                vinculos.remove(chave);
            } else {
                vinculos.put(chave, new LinkedHashMap<>(e.campos()));
            }
            return new Resultado(ResultadoAplicacao.APLICADO, null);
        }
        Mapeamento m = mapeamentos.get(e.canonicalId());
        if (m == null) {
            return switch (e.acao()) {
                case INSERIR -> {
                    Map<String, Object> linha = colunas(e);
                    long pgId = proximoId++;
                    tabela(e.entityType()).put(pgId, linha);
                    mapeamentos.put(e.canonicalId(), new Mapeamento(e.entityType(), pgId, e.occurredAt()));
                    yield new Resultado(ResultadoAplicacao.APLICADO, pgId);
                }
                case ATUALIZAR -> throw new EntidadeNaoSincronizadaException(e.entityType(), e.canonicalId(),
                        "atualização antes da criação");
                case EXCLUIR -> new Resultado(ResultadoAplicacao.OBSOLETO, null);
            };
        }
        if (e.acao() == Acao.INSERIR && "Transaction".equals(e.entityType())) {
            return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
        }
        if (m.lastOccurredAt() != null && !m.lastOccurredAt().isBefore(e.occurredAt())) {
            return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
        }
        if (e.acao() == Acao.EXCLUIR) {
            tabela(e.entityType()).remove(m.pgId());
        } else {
            Map<String, Object> linha = colunas(e);
            Map<String, Object> atual = tabela(e.entityType()).get(m.pgId());
            if (atual == null) {
                return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
            }
            if (e.endereco() == null) {
                linha.put("endereco", atual.get("endereco"));
            }
            tabela(e.entityType()).put(m.pgId(), linha);
        }
        mapeamentos.put(e.canonicalId(), new Mapeamento(m.entityType(), m.pgId(), e.occurredAt()));
        return new Resultado(ResultadoAplicacao.APLICADO, m.pgId());
    }

    private Resultado aplicarDecisao(EscritaNegocio e) {
        long transacao = pai(e, "transaction_id");
        Map<String, Object> atual = decisoes.get(transacao);
        Instant avaliada = (Instant) e.campos().get("evaluated_at");
        if (atual != null && !((Instant) atual.get("evaluated_at")).isBefore(avaliada)) {
            return new Resultado(ResultadoAplicacao.OBSOLETO, null);
        }
        Set<String> codigos = new LinkedHashSet<>(e.regras());
        codigos.remove(EscritaNegocio.REGRA_TEMPO_ESGOTADO);
        List<String> faltantes = codigos.stream().filter(c -> !catalogo.contains(c)).toList();
        if (!faltantes.isEmpty()) {
            throw new RegraDesconhecidaException(e.canonicalId(), faltantes);
        }
        decisoes.put(transacao, new LinkedHashMap<>(e.campos()));
        regrasDaDecisao.put(transacao, List.copyOf(codigos));
        return new Resultado(ResultadoAplicacao.APLICADO, null);
    }

    private Map<String, Object> colunas(EscritaNegocio e) {
        Map<String, Object> linha = new LinkedHashMap<>(e.campos());
        for (String coluna : e.chaves().keySet()) {
            linha.put(coluna, pai(e, coluna));
        }
        if (e.endereco() != null) {
            linha.put("endereco", new LinkedHashMap<>(e.endereco()));
        }
        return linha;
    }

    private long pai(EscritaNegocio e, String coluna) {
        Referencia ref = e.chaves().get(coluna);
        Mapeamento m = mapeamentos.get(ref.id());
        if (m == null || !m.entityType().equals(ref.entityType())) {
            throw new EntidadeNaoSincronizadaException(ref.entityType(), ref.id(), "pai de " + e.entityType());
        }
        return m.pgId();
    }

    private Map<Long, Map<String, Object>> tabela(String entityType) {
        return linhas.computeIfAbsent(entityType, k -> new LinkedHashMap<>());
    }

    /** Mapeamento do UUID, ou {@code null}. */
    public synchronized Mapeamento mapeamento(UUID id) {
        return mapeamentos.get(id);
    }

    /** Linha da entidade de UUID {@code id}, ou {@code null}. */
    public synchronized Map<String, Object> linha(UUID id) {
        Mapeamento m = mapeamentos.get(id);
        return m == null ? null : tabela(m.entityType()).get(m.pgId());
    }

    public synchronized int quantidade(String entityType) {
        return tabela(entityType).size();
    }

    /** Linha de {@code risk_decision} da transação de UUID {@code transacao}, ou {@code null}. */
    public synchronized Map<String, Object> decisao(UUID transacao) {
        Mapeamento m = mapeamentos.get(transacao);
        return m == null ? null : decisoes.get(m.pgId());
    }

    /** Códigos ligados à decisão da transação ({@code risk_decision_rule}), ou {@code null}. */
    public synchronized List<String> regrasDaDecisao(UUID transacao) {
        Mapeamento m = mapeamentos.get(transacao);
        return m == null ? null : regrasDaDecisao.get(m.pgId());
    }

    public synchronized Map<List<Long>, Map<String, Object>> vinculos() {
        return new LinkedHashMap<>(vinculos);
    }

    public synchronized List<EscritaNegocio> recebidas() {
        return List.copyOf(recebidas);
    }
}
