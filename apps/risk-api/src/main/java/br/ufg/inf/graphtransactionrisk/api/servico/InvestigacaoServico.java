package br.ufg.inf.graphtransactionrisk.api.servico;

import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.Ciclo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaDoDispositivo;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.ContaLaranja;
import br.ufg.inf.graphtransactionrisk.api.dto.InvestigacaoDto.DispositivoCompartilhado;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.Value;
import org.neo4j.driver.exceptions.ClientException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

/** Consultas de investigação de fraude no grafo (docs/modelo-grafo.md, seção 7). */
@Service
public class InvestigacaoServico {

    /** Máximo de transferências por ciclo aceito pela consulta. */
    public static final int MAX_TRANSFERENCIAS = 6;
    private static final String CODIGO_TEMPO_ESGOTADO = "Neo.ClientError.Transaction.TransactionTimedOut";

    /** Tempo máximo padrão (s) das consultas de ciclo, que crescem exponencialmente com o limite de saltos. */
    public static final int TEMPO_LIMITE_CICLOS_PADRAO_S = 10;

    private final Neo4jClient neo4j;
    private final Driver driver;
    private final TransactionConfig configCiclos;

    /**
     * Cria o serviço.
     *
     * @param neo4j              cliente do Neo4j para as consultas simples
     * @param driver             driver, usado na consulta de ciclos (tempo limite no servidor)
     * @param tempoLimiteCiclosS tempo máximo da consulta de ciclos, em segundos
     */
    public InvestigacaoServico(Neo4jClient neo4j, Driver driver,
            @org.springframework.beans.factory.annotation.Value("${risco.investigacao.tempo-limite-ciclos-s:"
                    + TEMPO_LIMITE_CICLOS_PADRAO_S + "}") int tempoLimiteCiclosS) {
        this.neo4j = neo4j;
        this.driver = driver;
        // O timeout é aplicado pelo servidor Neo4j, que interrompe a consulta. O timeout de transação do
        // Spring não chega ao servidor, por isso a consulta de ciclos usa o driver diretamente.
        this.configCiclos = TransactionConfig.builder()
                .withTimeout(Duration.ofSeconds(tempoLimiteCiclosS))
                .build();
    }

    /**
     * 7.1: dispositivos usados por pelo menos {@code minContas} contas, do mais compartilhado ao menos.
     *
     * @param minContas número mínimo de contas
     * @return os dispositivos
     */
    public List<DispositivoCompartilhado> dispositivosCompartilhados(long minContas) {
        return List.copyOf(neo4j.query("""
                        MATCH (d:Device)<-[:USES_DEVICE]-(a:Account)
                        WITH d, collect(DISTINCT a) AS contas
                        WHERE size(contas) >= $minContas
                        RETURN d.id AS id,
                               d.fingerprint AS fingerprint,
                               size(contas)  AS qtdContas,
                               [c IN contas | c.id] AS contas
                        ORDER BY qtdContas DESC, coalesce(d.fingerprint, d.id)""")
                .bind(minContas).to("minContas")
                .fetchAs(DispositivoCompartilhado.class)
                .mappedBy((tipos, r) -> new DispositivoCompartilhado(
                        texto(r.get("id")),
                        texto(r.get("fingerprint")),
                        r.get("qtdContas").asLong(),
                        r.get("contas").asList(Value::asString)))
                .all());
    }

    /**
     * 7.1: contas ligadas ao dispositivo (identificado pelo {@code id} ou pelo fingerprint), com titulares.
     *
     * @param dispositivo id ou fingerprint
     * @return as contas, vazio se o dispositivo não existe
     */
    public List<ContaDoDispositivo> contasDoDispositivo(String dispositivo) {
        return List.copyOf(neo4j.query("""
                        MATCH (d:Device)<-[:USES_DEVICE]-(a:Account)
                        WHERE d.id = $dispositivo OR d.fingerprint = $dispositivo
                        OPTIONAL MATCH (c:Customer)-[:OWNS]->(a)
                        RETURN a.id AS conta, a.number AS numero, c.name AS titular
                        ORDER BY numero""")
                .bind(dispositivo).to("dispositivo")
                .fetchAs(ContaDoDispositivo.class)
                .mappedBy((tipos, r) -> new ContaDoDispositivo(
                        texto(r.get("conta")), texto(r.get("numero")), texto(r.get("titular"))))
                .all());
    }

    /**
     * 7.2: ciclos simples de {@code minTransferencias} a {@code maxTransferencias} transferências desde
     * {@code desde}, cada ciclo uma única vez (a partir da conta de menor id), do maior valor ao menor.
     *
     * @param desde             início da janela
     * @param minTransferencias mínimo de transferências (no mínimo 2)
     * @param maxTransferencias máximo de transferências (até {@value #MAX_TRANSFERENCIAS})
     * @param limite            máximo de ciclos devolvidos
     * @return os ciclos
     * @throws ConsultaDemoradaException se a consulta passar do tempo máximo
     * @throws IllegalArgumentException  se os limites forem inválidos
     */
    public List<Ciclo> ciclos(Instant desde, int minTransferencias, int maxTransferencias, int limite) {
        if (minTransferencias < 2 || maxTransferencias < minTransferencias
                || maxTransferencias > MAX_TRANSFERENCIAS) {
            throw new IllegalArgumentException("limites de transferências inválidos");
        }
        // Os limites de um quantified path pattern não aceitam parâmetros; são inteiros validados acima.
        String consulta = """
                MATCH (a:Account)
                      ( (:Account)-[:SENT]->(t:Transaction WHERE t.timestamp >= datetime($desde))-[:RECEIVED_BY]->(y:Account) ){%d,%d}
                      (a)
                WHERE all(n IN y WHERE a.id <= n.id)
                  AND size(y) = size(reduce(s = [], n IN y |
                                            CASE WHEN n IN s THEN s ELSE s + n END))
                RETURN [a.id] + [n IN y | n.id] AS ciclo,
                       size(t)                  AS qtdTransferencias,
                       reduce(total = 0.0, tx IN t | total + tx.amount) AS valorTotal
                ORDER BY valorTotal DESC
                LIMIT $limite""".formatted(minTransferencias, maxTransferencias);
        try (Session sessao = driver.session()) {
            return sessao.executeRead(tx -> tx
                    .run(consulta, Map.<String, Object>of("desde", desde.toString(), "limite", limite))
                    .list(r -> new Ciclo(
                            r.get("ciclo").asList(Value::asString),
                            r.get("qtdTransferencias").asLong(),
                            r.get("valorTotal").asDouble())),
                    configCiclos);
        } catch (ClientException e) {
            if (e.code() != null && e.code().startsWith(CODIGO_TEMPO_ESGOTADO)) {
                throw new ConsultaDemoradaException("A consulta de ciclos excedeu o tempo máximo", e);
            }
            throw e;
        }
    }

    /**
     * 7.3: contas que recebem de pelo menos {@code minOrigens} origens distintas desde {@code desde} e
     * repassam pelo menos {@code razaoRepasse} (0 a 1) do que recebem.
     *
     * @param desde        início da janela
     * @param minOrigens   mínimo de origens distintas
     * @param razaoRepasse fração mínima repassada
     * @return as contas suspeitas, das que têm mais origens para as que têm menos
     */
    public List<ContaLaranja> contasLaranja(Instant desde, long minOrigens, double razaoRepasse) {
        return List.copyOf(neo4j.query("""
                        MATCH (a:Account)
                        OPTIONAL MATCH (o:Account)-[:SENT]->(tin:Transaction)-[:RECEIVED_BY]->(a)
                          WHERE tin.timestamp >= datetime($desde) AND o <> a
                        WITH a, count(DISTINCT o) AS qtdOrigens,
                                coalesce(sum(tin.amount), 0.0) AS totalEntrada
                        WHERE qtdOrigens >= $minOrigens
                        OPTIONAL MATCH (a)-[:SENT]->(tout:Transaction)
                          WHERE tout.timestamp >= datetime($desde)
                        WITH a, qtdOrigens, totalEntrada, coalesce(sum(tout.amount), 0.0) AS totalSaida
                        WHERE totalEntrada > 0 AND totalSaida / totalEntrada >= $razaoRepasse
                        RETURN a.id AS conta, qtdOrigens, totalEntrada, totalSaida,
                               totalSaida / totalEntrada AS razaoRepasse
                        ORDER BY qtdOrigens DESC, conta""")
                .bind(desde.toString()).to("desde")
                .bind(minOrigens).to("minOrigens")
                .bind(razaoRepasse).to("razaoRepasse")
                .fetchAs(ContaLaranja.class)
                .mappedBy((tipos, r) -> new ContaLaranja(
                        r.get("conta").asString(),
                        r.get("qtdOrigens").asLong(),
                        r.get("totalEntrada").asDouble(),
                        r.get("totalSaida").asDouble(),
                        r.get("razaoRepasse").asDouble()))
                .all());
    }

    /** Texto do valor, ou nulo se ausente (o driver devolve a string "null" para {@code asString()}). */
    private static String texto(Value valor) {
        return valor.isNull() ? null : valor.asString();
    }
}
