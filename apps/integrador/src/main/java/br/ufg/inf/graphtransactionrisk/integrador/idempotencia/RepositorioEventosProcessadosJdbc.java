package br.ufg.inf.graphtransactionrisk.integrador.idempotencia;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link RepositorioEventosProcessados} em JDBC sobre {@code integracao.processed_event}. A tabela é
 * criada por {@code MapeadorIdsJdbc.garantirEsquema()} (script {@code db/schema-integracao.sql}).
 *
 * <p><b>Conexão reaproveitada</b>, com a mesma disciplina do {@code MapeadorIdsJdbc}: obtida do
 * fornecedor na primeira operação; antes de reutilizá-la confere {@link Connection#isClosed()} e
 * {@link Connection#isValid(int)} (2 s) e, se não servir, fecha-a em silêncio e pede outra. Se uma
 * operação lançar {@link SQLException}, a conexão é descartada e a exceção vira
 * {@link EventosProcessadosException}. Usa {@code autoCommit} (cada operação é um comando só).
 *
 * <p><b>Threads.</b> A entrega é feita por uma única thread, então consultar e depois registrar é
 * seguro; mesmo assim o registro usa {@code INSERT ... ON CONFLICT DO NOTHING} e os métodos são
 * {@code synchronized} (o {@link #close()} do encerramento não corre contra um evento em andamento).
 *
 * <p><b>Fechamento.</b> {@link #close()} é idempotente; depois dele as operações falham com
 * {@link EventosProcessadosException}, sem reabrir.
 */
public final class RepositorioEventosProcessadosJdbc implements RepositorioEventosProcessados, AutoCloseable {

    static final String SELECIONAR = "SELECT 1 FROM integracao.processed_event WHERE event_id = ?";
    static final String INSERIR =
            "INSERT INTO integracao.processed_event (event_id) VALUES (?) ON CONFLICT DO NOTHING";

    /** Segundos de espera de {@link Connection#isValid(int)} ao revalidar a conexão. */
    static final int TEMPO_VALIDACAO_SEGUNDOS = 2;

    private static final System.Logger LOG = System.getLogger(RepositorioEventosProcessadosJdbc.class.getName());

    private final Supplier<Connection> conexoes;

    // Protegidos por "this".
    private Connection conexao;
    private boolean fechado;

    /**
     * Cria o repositório sem abrir conexão; a primeira é pedida na primeira operação.
     *
     * @param conexoes fornece uma conexão nova a cada chamada; o repositório só a pede quando não tem
     *                 uma conexão válida, reaproveita-a e a fecha ao descartá-la ou em {@link #close()}
     */
    public RepositorioEventosProcessadosJdbc(Supplier<Connection> conexoes) {
        this.conexoes = Objects.requireNonNull(conexoes, "conexoes");
    }

    /**
     * Repositório que abre conexões com {@link DriverManager} (uma por vez, reaproveitada). Nada é
     * aberto aqui: falha de conexão aparece na primeira operação.
     *
     * @param url     URL JDBC do PostgreSQL
     * @param usuario usuário do banco
     * @param senha   senha do banco
     * @return o repositório ainda sem conexão
     */
    public static RepositorioEventosProcessadosJdbc comDriverManager(String url, String usuario, String senha) {
        return new RepositorioEventosProcessadosJdbc(() -> {
            try {
                return DriverManager.getConnection(url, usuario, senha);
            } catch (SQLException e) {
                throw new EventosProcessadosException("Não foi possível conectar ao PostgreSQL em " + url + ": "
                        + e.getMessage(), e);
            }
        });
    }

    @Override
    public synchronized boolean jaProcessado(UUID eventId) {
        Objects.requireNonNull(eventId, "eventId");
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(SELECIONAR)) {
            ps.setObject(1, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            descartar();
            throw falha("consultar o eventId " + eventId, e);
        }
    }

    @Override
    public synchronized boolean registrar(UUID eventId) {
        Objects.requireNonNull(eventId, "eventId");
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(INSERIR)) {
            ps.setObject(1, eventId);
            return ps.executeUpdate() == 1; // 0 linhas: já estava registrado (ON CONFLICT)
        } catch (SQLException e) {
            descartar();
            throw falha("registrar o eventId " + eventId, e);
        }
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
            throw new EventosProcessadosException("O repositório de eventos processados já foi fechado");
        }
        if (conexao != null) {
            if (valida(conexao)) {
                return conexao;
            }
            LOG.log(System.Logger.Level.INFO, "Conexão com o PostgreSQL (processed_event) inválida; abrindo outra");
            descartar();
        }
        Connection nova = conexoes.get();
        if (nova == null) {
            throw new EventosProcessadosException("O fornecedor de conexões devolveu null");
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
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar a conexão do processed_event: " + e.getMessage());
        }
        conexao = null;
    }

    private static EventosProcessadosException falha(String acao, SQLException e) {
        return new EventosProcessadosException("Falha ao " + acao + " em integracao.processed_event: "
                + e.getMessage(), e);
    }
}
