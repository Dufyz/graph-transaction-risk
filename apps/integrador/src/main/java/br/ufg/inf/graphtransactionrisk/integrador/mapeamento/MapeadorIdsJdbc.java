package br.ufg.inf.graphtransactionrisk.integrador.mapeamento;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link MapeadorIds} em JDBC sobre {@code integracao.id_mapping} (schema em
 * {@code db/schema-integracao.sql}).
 *
 * <p><b>Conexão reaproveitada.</b> O mapeador guarda <em>uma</em> conexão, obtida do fornecedor na
 * primeira operação e reutilizada pelas seguintes (antes eram 2 a 4 conexões novas por evento).
 * Antes de reutilizá-la, confere {@link Connection#isClosed()} e {@link Connection#isValid(int)}
 * (2 s); se não servir, fecha-a em silêncio e pede outra ao fornecedor. Se uma operação lançar
 * {@link SQLException}, a conexão é descartada (fechada em silêncio) e a próxima operação abre outra;
 * a exceção é propagada como {@link MapeamentoIdsException}.
 *
 * <p><b>Threads.</b> A entrega dos eventos é feita por uma única thread, mas os métodos públicos são
 * {@code synchronized} para que a conexão compartilhada nunca seja usada por duas threads ao mesmo
 * tempo (por exemplo, o {@link #close()} do encerramento contra um evento em andamento).
 *
 * <p><b>Transação de {@link #aplicarSeMaisRecente}.</b> Usa a mesma conexão: {@code autoCommit} fica
 * {@code false} só durante a transação e volta a {@code true} depois do commit ou do rollback, também
 * em erro. Se o rollback falhar, a conexão é descartada em vez de reativar o {@code autoCommit} (o que
 * confirmaria a transação). Uma segunda conexão não é necessária: a escrita que roda com a transação
 * aberta só grava no Neo4j (os UUIDs já foram resolvidos na tradução). Se ela chamar
 * {@link #resolverOuCriar} ou {@link #buscar} no mesmo mapeador, o monitor é reentrante e a chamada
 * participa da mesma transação (sem deadlock); se a escrita falhar, o que ela inseriu também é
 * desfeito. Aninhar {@code aplicarSeMaisRecente} é recusado com {@link IllegalStateException}.
 *
 * <p><b>Fechamento.</b> {@link #close()} é idempotente e fecha a conexão em silêncio. Depois dele,
 * qualquer operação falha com {@link MapeamentoIdsException} ("mapeador fechado"), sem reabrir.
 *
 * <p>A criação é segura sob concorrência entre processos: {@code INSERT ... ON CONFLICT DO NOTHING}
 * seguido de {@code SELECT}, então dois integradores que vejam o mesmo {@code pgId} ao mesmo tempo
 * acabam com o mesmo UUID (o da linha que entrou primeiro), graças a {@code UNIQUE (entity_type, pg_id)}.
 */
public final class MapeadorIdsJdbc implements MapeadorIds, AutoCloseable {

    static final String SCRIPT_ESQUEMA = "/db/schema-integracao.sql";

    static final String SELECIONAR =
            "SELECT canonical_id FROM integracao.id_mapping WHERE entity_type = ? AND pg_id = ?";
    static final String INSERIR =
            "INSERT INTO integracao.id_mapping (canonical_id, entity_type, pg_id) VALUES (?, ?, ?) "
                    + "ON CONFLICT DO NOTHING";
    static final String MARCAR_APLICADO =
            "UPDATE integracao.id_mapping SET last_occurred_at = ? WHERE entity_type = ? AND pg_id = ? "
                    + "AND (last_occurred_at IS NULL OR last_occurred_at < ?)";

    /** Segundos de espera de {@link Connection#isValid(int)} ao revalidar a conexão. */
    static final int TEMPO_VALIDACAO_SEGUNDOS = 2;

    private static final System.Logger LOG = System.getLogger(MapeadorIdsJdbc.class.getName());

    private final Supplier<Connection> conexoes;
    private final Supplier<UUID> novosIds;

    // Protegidos por "this".
    private Connection conexao;
    private boolean emTransacao;
    private boolean fechado;

    /**
     * Cria o mapeador sem abrir conexão; a primeira é pedida na primeira operação.
     *
     * @param conexoes fornece uma conexão nova a cada chamada; o mapeador só a pede quando não tem
     *                 uma conexão válida, reaproveita-a e a fecha ao descartá-la ou em {@link #close()}
     */
    public MapeadorIdsJdbc(Supplier<Connection> conexoes) {
        this(conexoes, UUID::randomUUID);
    }

    /** Para testes: gerador de UUID previsível. */
    MapeadorIdsJdbc(Supplier<Connection> conexoes, Supplier<UUID> novosIds) {
        this.conexoes = Objects.requireNonNull(conexoes, "conexoes");
        this.novosIds = Objects.requireNonNull(novosIds, "novosIds");
    }

    /**
     * Mapeador que abre conexões com {@link DriverManager} (uma por vez, reaproveitada). Nada é
     * aberto aqui: falha de conexão aparece na primeira operação.
     *
     * @param url     URL JDBC do PostgreSQL
     * @param usuario usuário do banco
     * @param senha   senha do banco
     * @return o mapeador ainda sem conexão
     */
    public static MapeadorIdsJdbc comDriverManager(String url, String usuario, String senha) {
        return new MapeadorIdsJdbc(() -> {
            try {
                return DriverManager.getConnection(url, usuario, senha);
            } catch (SQLException e) {
                throw new MapeamentoIdsException("Não foi possível conectar ao PostgreSQL em " + url + ": "
                        + e.getMessage(), e);
            }
        });
    }

    /** Cria o schema {@code integracao} e suas tabelas, se ainda não existirem (script idempotente). */
    public synchronized void garantirEsquema() {
        String script = lerScript();
        Connection c = conexao();
        try (Statement st = c.createStatement()) {
            st.execute(script);
        } catch (SQLException e) {
            descartar();
            throw falha("criar o schema integracao", e);
        }
    }

    static String lerScript() {
        try (InputStream in = MapeadorIdsJdbc.class.getResourceAsStream(SCRIPT_ESQUEMA)) {
            if (in == null) {
                throw new MapeamentoIdsException("Recurso não encontrado: " + SCRIPT_ESQUEMA);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new MapeamentoIdsException("Falha ao ler " + SCRIPT_ESQUEMA, e);
        }
    }

    @Override
    public synchronized UUID resolverOuCriar(String entityType, long pgId) {
        Connection c = conexao();
        try {
            Optional<UUID> existente = selecionar(c, entityType, pgId);
            if (existente.isPresent()) {
                return existente.get();
            }
            try (PreparedStatement ps = c.prepareStatement(INSERIR)) {
                ps.setObject(1, novosIds.get());
                ps.setString(2, entityType);
                ps.setLong(3, pgId);
                ps.executeUpdate(); // 0 linhas: outro processo criou antes (ON CONFLICT)
            }
            return selecionar(c, entityType, pgId).orElseThrow(() -> new MapeamentoIdsException(
                    "Mapeamento de " + entityType + " pgId=" + pgId + " não encontrado logo após a inserção"));
        } catch (SQLException e) {
            descartar();
            throw falha("resolver o UUID de " + entityType + " pgId=" + pgId, e);
        }
    }

    @Override
    public synchronized Optional<UUID> buscar(String entityType, long pgId) {
        Connection c = conexao();
        try {
            return selecionar(c, entityType, pgId);
        } catch (SQLException e) {
            descartar();
            throw falha("buscar o UUID de " + entityType + " pgId=" + pgId, e);
        }
    }

    @Override
    public synchronized ResultadoAplicacao aplicarSeMaisRecente(String entityType, long pgId, Instant occurredAt,
                                                                Runnable escrita) {
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(escrita, "escrita");
        if (emTransacao) {
            throw new IllegalStateException("aplicarSeMaisRecente não pode ser chamado dentro de outra escrita");
        }
        String acao = "registrar last_occurred_at de " + entityType + " pgId=" + pgId;
        Connection c = conexao();
        try {
            c.setAutoCommit(false);
        } catch (SQLException e) {
            descartar();
            throw falha(acao, e);
        }
        emTransacao = true;
        boolean encerrada = true;   // commit ou rollback funcionou: pode reativar o autoCommit
        boolean descartarAoFim = false;
        try {
            int alteradas;
            try (PreparedStatement ps = c.prepareStatement(MARCAR_APLICADO)) {
                OffsetDateTime momento = OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC);
                ps.setObject(1, momento);
                ps.setString(2, entityType);
                ps.setLong(3, pgId);
                ps.setObject(4, momento);
                alteradas = ps.executeUpdate();
            }
            if (alteradas == 0) {
                c.rollback();
                return ResultadoAplicacao.OBSOLETO;
            }
            // A linha fica travada até o commit: eventos da mesma entidade não se cruzam.
            escrita.run();
            c.commit();
            return ResultadoAplicacao.APLICADO;
        } catch (SQLException e) {
            encerrada = desfazer(c);
            descartarAoFim = true;
            throw falha(acao, e);
        } catch (RuntimeException | Error e) {
            encerrada = desfazer(c);
            throw e;
        } finally {
            emTransacao = false;
            // sem rollback confirmado, reativar o autoCommit confirmaria a transação: só descarta
            if (!encerrada || !restaurarAutoCommit(c) || descartarAoFim) {
                descartar();
            }
        }
    }

    /** Fecha a conexão em silêncio. Idempotente; depois dele as operações falham. */
    @Override
    public synchronized void close() {
        fechado = true;
        fecharEmSilencio(conexao);
        conexao = null;
    }

    /** A conexão reaproveitada, revalidada; abre outra se não houver ou se não servir mais. */
    private Connection conexao() {
        if (fechado) {
            throw new MapeamentoIdsException("O mapeador de IDs já foi fechado");
        }
        if (conexao != null) {
            if (emTransacao || valida(conexao)) {
                return conexao; // dentro da transação, revalidar seria inútil: é ela ou nada
            }
            LOG.log(System.Logger.Level.INFO, "Conexão com o PostgreSQL inválida; abrindo outra");
            descartar();
        }
        Connection nova = conexoes.get();
        if (nova == null) {
            throw new MapeamentoIdsException("O fornecedor de conexões devolveu null");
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

    /** Fecha e esquece a conexão, exceto no meio da transação (quem a abriu decide no fim). */
    private void descartar() {
        if (!emTransacao) {
            fecharEmSilencio(conexao);
            conexao = null;
        }
    }

    private static void fecharEmSilencio(Connection c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (SQLException | RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar a conexão do id_mapping: " + e.getMessage());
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

    private static Optional<UUID> selecionar(Connection c, String entityType, long pgId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SELECIONAR)) {
            ps.setString(1, entityType);
            ps.setLong(2, pgId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getObject(1, UUID.class)) : Optional.empty();
            }
        }
    }

    /** @return se o rollback funcionou; se não, a conexão não pode voltar a ser usada */
    private static boolean desfazer(Connection c) {
        try {
            c.rollback();
            return true;
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.WARNING, "Falha ao desfazer a transação do id_mapping: " + e.getMessage());
            return false;
        }
    }

    private static MapeamentoIdsException falha(String acao, SQLException e) {
        return new MapeamentoIdsException("Falha ao " + acao + " em integracao.id_mapping: " + e.getMessage(), e);
    }
}
