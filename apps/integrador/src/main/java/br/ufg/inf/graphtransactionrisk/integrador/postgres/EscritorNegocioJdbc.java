package br.ufg.inf.graphtransactionrisk.integrador.postgres;

import br.ufg.inf.graphtransactionrisk.integrador.mapeamento.MapeadorIds.ResultadoAplicacao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Acao;
import br.ufg.inf.graphtransactionrisk.integrador.postgres.EscritaNegocio.Referencia;
import br.ufg.inf.graphtransactionrisk.integrador.traducao.DadoInvalidoException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link EscritorNegocio} em JDBC sobre as tabelas de negócio ({@code db/schema-negocio.sql}) e
 * {@code integracao.id_mapping}. Grava direto por JDBC, sem passar pelo desktop: nada é publicado em
 * {@code spd.pg.events} ("sem eco", regra 8 de docs/mapeamento-ids.md).
 *
 * <p><b>Regras</b> (docs/sincronizacao-api-postgres.md):
 * <ul>
 *   <li>UUID sem linha em {@code id_mapping}: {@code INSERT ... RETURNING id} da linha de negócio e
 *       {@code INSERT} do mapeamento com {@code last_occurred_at = occurredAt}. Cliente: insere o
 *       {@code address} e depois o {@code customer} com o {@code address_id}. Um {@code *.updated} de
 *       UUID não mapeado lança {@link EntidadeNaoSincronizadaException}; um {@code *.deleted} não tem
 *       o que excluir ({@code OBSOLETO}).</li>
 *   <li>UUID mapeado: {@code UPDATE} (ou {@code DELETE}) da linha do {@code pg_id}, só se
 *       {@code occurredAt > last_occurred_at}; o avanço de {@code last_occurred_at} é feito na mesma
 *       transação (regra 7). Evento mais antigo: {@code OBSOLETO}, nada muda. Cliente: atualiza
 *       também o {@code address} ligado (se o evento o traz) e, na exclusão, remove os dois. O
 *       mapeamento é mantido depois da exclusão (regra 6). Transação já mapeada é duplicata lógica:
 *       {@code OBSOLETO}, sem reescrever.</li>
 *   <li>Chaves estrangeiras: UUID → {@code pg_id} pelo {@code id_mapping}; pai sem mapeamento lança
 *       {@link EntidadeNaoSincronizadaException}. Nenhuma linha "esboço" é criada.</li>
 *   <li>{@code AccountDevice}: sem {@code id_mapping}; {@code linked} faz upsert por
 *       ({@code account_id}, {@code device_id}) e {@code unlinked} remove a linha. A ordem desses
 *       eventos não é controlada.</li>
 *   <li>{@code RiskDecision} ({@code transaction.decided}): sem {@code id_mapping} próprio; o
 *       {@code transaction_id} é o {@code pg_id} da transação ({@code canonicalId}), resolvido como
 *       chave estrangeira (transação não mapeada lança {@link EntidadeNaoSincronizadaException}).
 *       Upsert em {@code risk_decision} por {@code transaction_id}, só se {@code evaluated_at} for
 *       mais recente que o gravado (senão {@code OBSOLETO}); depois os códigos de regra são
 *       procurados em {@code risk_rule.code} numa única consulta e as ligações em
 *       {@code risk_decision_rule} são apagadas e regravadas. {@code TEMPO_ESGOTADO} é ignorado na
 *       ligação; qualquer outro código fora do catálogo lança {@link RegraDesconhecidaException}.
 *       {@code last_occurred_at} da transação não é lido nem alterado.</li>
 * </ul>
 *
 * <p><b>Transação e erros.</b> Cada {@link #aplicar} roda numa transação ({@code autoCommit} falso só
 * durante ela): {@code commit} quando o resultado é {@code APLICADO}, {@code rollback} em
 * {@code OBSOLETO} e em qualquer exceção. Violação de restrição (SQLState {@code 23xxx}) vira
 * {@link RestricaoNegocioException} (sem retry); as demais {@link SQLException} viram
 * {@link NegocioException} e a conexão é descartada.
 *
 * <p><b>Conexão própria e reaproveitada</b>, com a disciplina do {@code MapeadorIdsJdbc}: obtida do
 * fornecedor no primeiro uso; antes de reutilizá-la confere {@link Connection#isClosed()} e
 * {@link Connection#isValid(int)} (2 s) e, se não servir, fecha-a em silêncio e pede outra. Os
 * métodos são {@code synchronized}. {@link #close()} é idempotente; depois dele as operações falham
 * com {@link NegocioException}, sem reabrir.
 */
public final class EscritorNegocioJdbc implements EscritorNegocio, AutoCloseable {

    static final String BUSCAR_MAPEAMENTO =
            "SELECT entity_type, pg_id FROM integracao.id_mapping WHERE canonical_id = ? FOR UPDATE";
    static final String BUSCAR_PAI =
            "SELECT pg_id FROM integracao.id_mapping WHERE canonical_id = ? AND entity_type = ?";
    static final String INSERIR_MAPEAMENTO = "INSERT INTO integracao.id_mapping "
            + "(canonical_id, entity_type, pg_id, last_occurred_at) VALUES (?, ?, ?, ?)";
    static final String MARCAR_APLICADO = "UPDATE integracao.id_mapping SET last_occurred_at = ? "
            + "WHERE canonical_id = ? AND (last_occurred_at IS NULL OR last_occurred_at < ?)";
    static final String VINCULAR = "INSERT INTO account_device (account_id, device_id, first_seen, last_seen) "
            + "VALUES (?, ?, ?, ?) ON CONFLICT (account_id, device_id) "
            + "DO UPDATE SET first_seen = EXCLUDED.first_seen, last_seen = EXCLUDED.last_seen";
    static final String DESVINCULAR = "DELETE FROM account_device WHERE account_id = ? AND device_id = ?";
    /** Upsert da decisão; não altera nada (0 linhas) se a gravada não for mais antiga. */
    static final String GRAVAR_DECISAO = "INSERT INTO risk_decision (transaction_id, score, decision, evaluated_at) "
            + "VALUES (?, ?, ?, ?) ON CONFLICT (transaction_id) DO UPDATE SET score = EXCLUDED.score, "
            + "decision = EXCLUDED.decision, evaluated_at = EXCLUDED.evaluated_at "
            + "WHERE risk_decision.evaluated_at < EXCLUDED.evaluated_at";
    static final String BUSCAR_REGRAS = "SELECT code, id FROM risk_rule WHERE code = ANY (?)";
    static final String DESLIGAR_REGRAS = "DELETE FROM risk_decision_rule WHERE transaction_id = ?";
    static final String LIGAR_REGRA = "INSERT INTO risk_decision_rule (transaction_id, rule_id) VALUES (?, ?)";

    /** Tabela de cada entidade com ID próprio (nomes fixos: o SQL é montado a partir deles). */
    static final Map<String, String> TABELAS = Map.of(
            "Customer", "customer",
            "Account", "account",
            "Device", "device",
            "Transaction", "\"transaction\"");

    static final String TABELA_ENDERECO = "address";

    /** Segundos de espera de {@link Connection#isValid(int)} ao revalidar a conexão. */
    static final int TEMPO_VALIDACAO_SEGUNDOS = 2;

    private static final System.Logger LOG = System.getLogger(EscritorNegocioJdbc.class.getName());

    private final Supplier<Connection> conexoes;

    // Protegidos por "this".
    private Connection conexao;
    private boolean fechado;

    /**
     * Cria o escritor sem abrir conexão; a primeira é pedida na primeira operação.
     *
     * @param conexoes fornece uma conexão nova a cada chamada; o escritor só a pede quando não tem
     *                 uma conexão válida, reaproveita-a e a fecha ao descartá-la ou em {@link #close()}
     */
    public EscritorNegocioJdbc(Supplier<Connection> conexoes) {
        this.conexoes = Objects.requireNonNull(conexoes, "conexoes");
    }

    /**
     * Escritor que abre conexões com {@link DriverManager} (uma por vez, reaproveitada). Nada é
     * aberto aqui: falha de conexão aparece na primeira operação.
     *
     * @param url     URL JDBC do PostgreSQL
     * @param usuario usuário do banco
     * @param senha   senha do banco
     * @return o escritor ainda sem conexão
     */
    public static EscritorNegocioJdbc comDriverManager(String url, String usuario, String senha) {
        return new EscritorNegocioJdbc(() -> {
            try {
                return DriverManager.getConnection(url, usuario, senha);
            } catch (SQLException e) {
                throw new NegocioException("Não foi possível conectar ao PostgreSQL em " + url + ": "
                        + e.getMessage(), e);
            }
        });
    }

    @Override
    public synchronized Resultado aplicar(EscritaNegocio escrita) {
        Objects.requireNonNull(escrita, "escrita");
        String acao = escrita.acao() + " de " + escrita.entityType() + " "
                + (escrita.canonicalId() == null ? escrita.chaves().values() : escrita.canonicalId());
        Connection c = conexao();
        boolean encerrada = true;   // commit ou rollback funcionou: pode reativar o autoCommit
        boolean descartarAoFim = false;
        try {
            c.setAutoCommit(false);
            Resultado resultado = switch (escrita.entityType()) {
                case EscritaNegocio.ACCOUNT_DEVICE -> aplicarVinculo(c, escrita);
                case EscritaNegocio.RISK_DECISION -> aplicarDecisao(c, escrita);
                default -> aplicarEntidade(c, escrita);
            };
            if (resultado.resultado() == ResultadoAplicacao.APLICADO) {
                c.commit();
            } else {
                c.rollback();
            }
            return resultado;
        } catch (SQLException e) {
            encerrada = desfazer(c);
            if (restricao(e)) {
                throw new RestricaoNegocioException("PostgreSQL recusou " + acao + " (SQLState " + e.getSQLState()
                        + "): " + e.getMessage(), e);
            }
            descartarAoFim = true;
            throw new NegocioException("Falha ao aplicar " + acao + " no PostgreSQL: " + e.getMessage(), e);
        } catch (RuntimeException | Error e) {
            encerrada = desfazer(c);
            throw e;
        } finally {
            // sem rollback confirmado, reativar o autoCommit confirmaria a transação: só descarta
            if (!encerrada || !restaurarAutoCommit(c) || descartarAoFim) {
                descartar();
            }
        }
    }

    private Resultado aplicarEntidade(Connection c, EscritaNegocio e) throws SQLException {
        String tabela = TABELAS.get(e.entityType());
        if (tabela == null) {
            throw new IllegalArgumentException("Entidade sem tabela de negócio: " + e.entityType());
        }
        Mapeamento m = buscarMapeamento(c, e.canonicalId());
        if (m != null && !m.entityType().equals(e.entityType())) {
            throw new DadoInvalidoException("UUID " + e.canonicalId() + " já está mapeado para " + m.entityType()
                    + ", não para " + e.entityType());
        }
        if (m == null) {
            return switch (e.acao()) {
                case INSERIR -> new Resultado(ResultadoAplicacao.APLICADO, inserir(c, tabela, e));
                case ATUALIZAR -> throw new EntidadeNaoSincronizadaException(e.entityType(), e.canonicalId(),
                        "atualização antes da criação");
                case EXCLUIR -> {
                    LOG.log(System.Logger.Level.INFO, "{0} {1} nunca foi sincronizado no PostgreSQL; nada a excluir",
                            e.entityType(), e.canonicalId());
                    yield new Resultado(ResultadoAplicacao.OBSOLETO, null);
                }
            };
        }
        if (e.acao() == Acao.INSERIR && "Transaction".equals(e.entityType())) {
            LOG.log(System.Logger.Level.INFO, "Transaction {0} já existe (pg_id={1}); duplicata lógica, não reescrita",
                    e.canonicalId(), m.pgId());
            return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
        }
        if (!marcarAplicado(c, e.canonicalId(), e.occurredAt())) {
            return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
        }
        boolean alterou = e.acao() == Acao.EXCLUIR ? excluir(c, tabela, e, m.pgId()) : atualizar(c, tabela, e, m.pgId());
        if (!alterou && e.acao() != Acao.EXCLUIR) {
            // a linha foi excluída (pelo desktop ou por um *.deleted): não há o que atualizar
            LOG.log(System.Logger.Level.INFO, "{0} {1} (pg_id={2}) não existe mais no PostgreSQL; atualização descartada",
                    e.entityType(), e.canonicalId(), m.pgId());
            return new Resultado(ResultadoAplicacao.OBSOLETO, m.pgId());
        }
        return new Resultado(ResultadoAplicacao.APLICADO, m.pgId());
    }

    private Resultado aplicarVinculo(Connection c, EscritaNegocio e) throws SQLException {
        long conta = resolverPai(c, e, "account_id");
        long dispositivo = resolverPai(c, e, "device_id");
        if (e.acao() == Acao.EXCLUIR) {
            try (PreparedStatement ps = c.prepareStatement(DESVINCULAR)) {
                ps.setLong(1, conta);
                ps.setLong(2, dispositivo);
                ps.executeUpdate();
            }
        } else {
            try (PreparedStatement ps = c.prepareStatement(VINCULAR)) {
                ps.setLong(1, conta);
                ps.setLong(2, dispositivo);
                definir(ps, 3, e.campos().get("first_seen"));
                definir(ps, 4, e.campos().get("last_seen"));
                ps.executeUpdate();
            }
        }
        return new Resultado(ResultadoAplicacao.APLICADO, null);
    }

    /**
     * Decisão de risco: upsert ordenado por {@code evaluated_at} e regravação das regras. O
     * {@code pgId} do resultado é sempre {@code null}: a decisão não tem linha própria em
     * {@code id_mapping} nem nó no Neo4j.
     */
    private Resultado aplicarDecisao(Connection c, EscritaNegocio e) throws SQLException {
        if (e.acao() != Acao.INSERIR) {
            throw new IllegalArgumentException("RiskDecision só aceita INSERIR (upsert): " + e.acao());
        }
        long transacao = resolverPai(c, e, "transaction_id");
        try (PreparedStatement ps = c.prepareStatement(GRAVAR_DECISAO)) {
            ps.setLong(1, transacao);
            definir(ps, 2, e.campos().get("score"));
            definir(ps, 3, e.campos().get("decision"));
            definir(ps, 4, e.campos().get("evaluated_at"));
            if (ps.executeUpdate() == 0) {
                LOG.log(System.Logger.Level.INFO, "Decisão de risco da Transaction {0} (evaluatedAt={1}) não é mais "
                        + "recente que a gravada; descartada", e.canonicalId(), e.campos().get("evaluated_at"));
                return new Resultado(ResultadoAplicacao.OBSOLETO, null);
            }
        }
        List<Long> regras = resolverRegras(c, e);
        try (PreparedStatement ps = c.prepareStatement(DESLIGAR_REGRAS)) {
            ps.setLong(1, transacao);
            ps.executeUpdate();
        }
        if (!regras.isEmpty()) {
            try (PreparedStatement ps = c.prepareStatement(LIGAR_REGRA)) {
                for (long regra : regras) {
                    ps.setLong(1, transacao);
                    ps.setLong(2, regra);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        return new Resultado(ResultadoAplicacao.APLICADO, null);
    }

    /**
     * {@code id} de cada código em {@code risk_rule} (uma consulta só), sem repetidos e sem
     * {@code TEMPO_ESGOTADO}; código fora do catálogo lança {@link RegraDesconhecidaException}.
     */
    private static List<Long> resolverRegras(Connection c, EscritaNegocio e) throws SQLException {
        Set<String> codigos = new LinkedHashSet<>(e.regras());
        if (codigos.remove(EscritaNegocio.REGRA_TEMPO_ESGOTADO)) {
            LOG.log(System.Logger.Level.DEBUG, "Transaction {0}: {1} não é regra do catálogo; ignorado na ligação "
                    + "com risk_rule", e.canonicalId(), EscritaNegocio.REGRA_TEMPO_ESGOTADO);
        }
        if (codigos.isEmpty()) {
            return List.of();
        }
        Map<String, Long> ids = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(BUSCAR_REGRAS)) {
            ps.setArray(1, c.createArrayOf("varchar", codigos.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.put(rs.getString(1), rs.getLong(2));
                }
            }
        }
        List<String> faltantes = codigos.stream().filter(codigo -> !ids.containsKey(codigo)).toList();
        if (!faltantes.isEmpty()) {
            throw new RegraDesconhecidaException(e.canonicalId(), faltantes);
        }
        return codigos.stream().map(ids::get).toList();
    }

    /** INSERT da linha (e do endereço, no cliente) e do mapeamento; devolve o {@code pg_id} gerado. */
    private long inserir(Connection c, String tabela, EscritaNegocio e) throws SQLException {
        Map<String, Object> colunas = new LinkedHashMap<>(e.campos());
        for (String coluna : e.chaves().keySet()) {
            colunas.put(coluna, resolverPai(c, e, coluna));
        }
        if ("Customer".equals(e.entityType())) {
            if (e.endereco() == null) {
                throw new DadoInvalidoException("Customer " + e.canonicalId() + " sem endereço: customer.address_id é obrigatório");
            }
            colunas.put("address_id", inserirLinha(c, TABELA_ENDERECO, e.endereco()));
        }
        long pgId = inserirLinha(c, tabela, colunas);
        try (PreparedStatement ps = c.prepareStatement(INSERIR_MAPEAMENTO)) {
            ps.setObject(1, e.canonicalId());
            ps.setString(2, e.entityType());
            ps.setLong(3, pgId);
            ps.setObject(4, utc(e.occurredAt()));
            ps.executeUpdate();
        }
        return pgId;
    }

    /** @return se a linha existia */
    private boolean atualizar(Connection c, String tabela, EscritaNegocio e, long pgId) throws SQLException {
        Map<String, Object> colunas = new LinkedHashMap<>(e.campos());
        for (String coluna : e.chaves().keySet()) {
            colunas.put(coluna, resolverPai(c, e, coluna));
        }
        boolean cliente = "Customer".equals(e.entityType());
        String sql = sqlUpdate(tabela, colunas.keySet()) + (cliente ? " RETURNING address_id" : "");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = definirTodos(ps, colunas.values());
            ps.setLong(i, pgId);
            if (!cliente) {
                return ps.executeUpdate() > 0;
            }
            Long enderecoId;
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                enderecoId = rs.getLong(1);
            }
            if (e.endereco() != null) {
                atualizarLinha(c, TABELA_ENDERECO, e.endereco(), enderecoId);
            }
            return true;
        }
    }

    /** @return se a linha existia */
    private boolean excluir(Connection c, String tabela, EscritaNegocio e, long pgId) throws SQLException {
        if (!"Customer".equals(e.entityType())) {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + tabela + " WHERE id = ?")) {
                ps.setLong(1, pgId);
                return ps.executeUpdate() > 0;
            }
        }
        Long enderecoId = null;
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM customer WHERE id = ? RETURNING address_id")) {
            ps.setLong(1, pgId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    enderecoId = rs.getLong(1);
                }
            }
        }
        if (enderecoId == null) {
            return false;
        }
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + TABELA_ENDERECO + " WHERE id = ?")) {
            ps.setLong(1, enderecoId);
            ps.executeUpdate();
        }
        return true;
    }

    private static long inserirLinha(Connection c, String tabela, Map<String, Object> colunas) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sqlInsert(tabela, colunas.keySet()))) {
            definirTodos(ps, colunas.values());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new NegocioException("INSERT em " + tabela + " não devolveu o id");
                }
                return rs.getLong(1);
            }
        }
    }

    private static void atualizarLinha(Connection c, String tabela, Map<String, Object> colunas, long id)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sqlUpdate(tabela, colunas.keySet()))) {
            ps.setLong(definirTodos(ps, colunas.values()), id);
            ps.executeUpdate();
        }
    }

    static String sqlInsert(String tabela, Iterable<String> colunas) {
        List<String> nomes = new ArrayList<>();
        colunas.forEach(nomes::add);
        return "INSERT INTO " + tabela + " (" + String.join(", ", nomes) + ") VALUES ("
                + String.join(", ", Collections.nCopies(nomes.size(), "?")) + ") RETURNING id";
    }

    static String sqlUpdate(String tabela, Iterable<String> colunas) {
        List<String> atribuicoes = new ArrayList<>();
        colunas.forEach(coluna -> atribuicoes.add(coluna + " = ?"));
        return "UPDATE " + tabela + " SET " + String.join(", ", atribuicoes) + " WHERE id = ?";
    }

    /** @return o índice do próximo parâmetro */
    private static int definirTodos(PreparedStatement ps, Iterable<Object> valores) throws SQLException {
        int i = 1;
        for (Object valor : valores) {
            definir(ps, i++, valor);
        }
        return i;
    }

    private static void definir(PreparedStatement ps, int i, Object valor) throws SQLException {
        ps.setObject(i, valor instanceof Instant instante ? utc(instante) : valor);
    }

    private record Mapeamento(String entityType, long pgId) {
    }

    private static Mapeamento buscarMapeamento(Connection c, UUID canonicalId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(BUSCAR_MAPEAMENTO)) {
            ps.setObject(1, canonicalId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Mapeamento(rs.getString(1), rs.getLong(2)) : null;
            }
        }
    }

    /** {@code pg_id} do pai referenciado pela coluna; sem mapeamento, {@link EntidadeNaoSincronizadaException}. */
    private static long resolverPai(Connection c, EscritaNegocio e, String coluna) throws SQLException {
        Referencia pai = e.chaves().get(coluna);
        if (pai == null) {
            throw new DadoInvalidoException("chave " + coluna + " ausente na escrita de " + e.entityType());
        }
        try (PreparedStatement ps = c.prepareStatement(BUSCAR_PAI)) {
            ps.setObject(1, pai.id());
            ps.setString(2, pai.entityType());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getLong(1);
                }
            }
        }
        String filho = e.canonicalId() == null ? e.entityType() : e.entityType() + " " + e.canonicalId();
        throw new EntidadeNaoSincronizadaException(pai.entityType(), pai.id(), "pai de " + filho + " em " + coluna);
    }

    /** Avança {@code last_occurred_at}; {@code false} se o evento não é mais recente que o último aplicado. */
    private static boolean marcarAplicado(Connection c, UUID canonicalId, Instant occurredAt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(MARCAR_APLICADO)) {
            OffsetDateTime momento = utc(occurredAt);
            ps.setObject(1, momento);
            ps.setObject(2, canonicalId);
            ps.setObject(3, momento);
            return ps.executeUpdate() > 0;
        }
    }

    private static OffsetDateTime utc(Instant instante) {
        return OffsetDateTime.ofInstant(instante, ZoneOffset.UTC);
    }

    /** Violação de restrição de integridade (classe 23 do SQLState). */
    static boolean restricao(SQLException e) {
        return e.getSQLState() != null && e.getSQLState().startsWith("23");
    }

    /** Fecha a conexão em silêncio. Idempotente; depois dele as operações falham. */
    @Override
    public synchronized void close() {
        fechado = true;
        descartar();
    }

    /** A conexão reaproveitada, revalidada; abre outra se não houver ou se não servir mais. */
    private Connection conexao() {
        if (fechado) {
            throw new NegocioException("O escritor de negócio já foi fechado");
        }
        if (conexao != null) {
            if (valida(conexao)) {
                return conexao;
            }
            LOG.log(System.Logger.Level.INFO, "Conexão com o PostgreSQL (negócio) inválida; abrindo outra");
            descartar();
        }
        Connection nova = conexoes.get();
        if (nova == null) {
            throw new NegocioException("O fornecedor de conexões devolveu null");
        }
        conexao = nova;
        return nova;
    }

    private static boolean valida(Connection c) {
        try {
            return !c.isClosed() && c.isValid(TEMPO_VALIDACAO_SEGUNDOS);
        } catch (SQLException e) {
            return false;
        }
    }

    private void descartar() {
        if (conexao == null) {
            return;
        }
        try {
            conexao.close();
        } catch (SQLException | RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar a conexão do escritor de negócio: " + e.getMessage());
        }
        conexao = null;
    }

    /** @return se o rollback funcionou; se não, a conexão não pode voltar a ser usada */
    private static boolean desfazer(Connection c) {
        try {
            c.rollback();
            return true;
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.WARNING, "Falha ao desfazer a transação de negócio: " + e.getMessage());
            return false;
        }
    }

    private static boolean restaurarAutoCommit(Connection c) {
        try {
            c.setAutoCommit(true);
            return true;
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.WARNING, "Falha ao reativar o autoCommit; descartando a conexão: "
                    + e.getMessage());
            return false;
        }
    }
}
