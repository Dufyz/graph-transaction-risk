package br.ufg.inf.graphtransactionrisk.integrador.falhas;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link RepositorioDeadLetter} em JDBC sobre {@code integracao.dead_letter}. A tabela é criada por
 * {@code MapeadorIdsJdbc.garantirEsquema()} (script {@code db/schema-integracao.sql}).
 *
 * <p><b>Conexão própria e reaproveitada</b>, com a mesma disciplina do
 * {@code RepositorioEventosProcessadosJdbc}: obtida do fornecedor na primeira operação; antes de
 * reutilizá-la confere {@link Connection#isClosed()} e {@link Connection#isValid(int)} (2 s) e, se
 * não servir, fecha-a em silêncio e pede outra. Se uma operação lançar {@link SQLException}, a
 * conexão é descartada e a exceção vira {@link DeadLetterException}. Usa {@code autoCommit} (cada
 * operação é um comando só). Ser uma conexão separada importa: a dead letter é gravada justamente
 * quando a do mapeador pode ter falhado.
 *
 * <p><b>Threads.</b> A rota (thread de entrega) e o reprocessador (thread própria) usam o
 * repositório; os métodos são {@code synchronized}.
 *
 * <p><b>Fechamento.</b> {@link #close()} é idempotente; depois dele as operações falham com
 * {@link DeadLetterException}, sem reabrir.
 */
public final class RepositorioDeadLetterJdbc implements RepositorioDeadLetter, AutoCloseable {

    static final String INSERIR = "INSERT INTO integracao.dead_letter "
            + "(canal, event_id, event_type, entity_type, status, erro, tentativas, evento) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id";
    static final String PENDENTES = "SELECT id, canal, event_id, event_type, entity_type, status, erro, tentativas, "
            + "reprocessos, criado_em, atualizado_em, evento FROM integracao.dead_letter "
            + "WHERE status = 'PENDENTE' ORDER BY criado_em, id LIMIT ?";
    static final String MARCAR_REPROCESSADO = "UPDATE integracao.dead_letter "
            + "SET status = 'REPROCESSADO', atualizado_em = now() WHERE id = ?";
    static final String REGISTRAR_FALHA = "UPDATE integracao.dead_letter "
            + "SET status = ?, erro = ?, reprocessos = reprocessos + 1, atualizado_em = now() WHERE id = ?";

    /** Segundos de espera de {@link Connection#isValid(int)} ao revalidar a conexão. */
    static final int TEMPO_VALIDACAO_SEGUNDOS = 2;

    private static final System.Logger LOG = System.getLogger(RepositorioDeadLetterJdbc.class.getName());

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
    public RepositorioDeadLetterJdbc(Supplier<Connection> conexoes) {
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
    public static RepositorioDeadLetterJdbc comDriverManager(String url, String usuario, String senha) {
        return new RepositorioDeadLetterJdbc(() -> {
            try {
                return DriverManager.getConnection(url, usuario, senha);
            } catch (SQLException e) {
                throw new DeadLetterException("Não foi possível conectar ao PostgreSQL em " + url + ": "
                        + e.getMessage(), e);
            }
        });
    }

    @Override
    public synchronized long registrar(DeadLetter.Nova nova) {
        Objects.requireNonNull(nova, "nova");
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(INSERIR)) {
            ps.setString(1, nova.canal());
            ps.setObject(2, nova.eventId());
            ps.setString(3, nova.eventType());
            ps.setString(4, nova.entityType());
            ps.setString(5, nova.status().name());
            ps.setString(6, nova.erro());
            ps.setInt(7, nova.tentativas());
            ps.setString(8, nova.evento());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new DeadLetterException("INSERT em integracao.dead_letter não devolveu o id");
                }
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            descartar();
            throw falha("gravar a dead letter do eventId " + nova.eventId(), e);
        }
    }

    @Override
    public synchronized List<DeadLetter> pendentes(int limite) {
        if (limite < 1) {
            throw new IllegalArgumentException("limite deve ser ≥ 1: " + limite);
        }
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(PENDENTES)) {
            ps.setInt(1, limite);
            List<DeadLetter> lidas = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lidas.add(ler(rs));
                }
            }
            return lidas;
        } catch (SQLException e) {
            descartar();
            throw falha("listar as dead letters pendentes", e);
        }
    }

    @Override
    public synchronized void marcarReprocessado(long id) {
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(MARCAR_REPROCESSADO)) {
            ps.setLong(1, id);
            exigirUma(ps.executeUpdate(), id);
        } catch (SQLException e) {
            descartar();
            throw falha("marcar a dead letter " + id + " como REPROCESSADO", e);
        }
    }

    @Override
    public synchronized void registrarFalhaReprocesso(long id, StatusDeadLetter status, String erro) {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(erro, "erro");
        if (status == StatusDeadLetter.REPROCESSADO) {
            throw new IllegalArgumentException("Use marcarReprocessado para REPROCESSADO");
        }
        Connection c = conexao();
        try (PreparedStatement ps = c.prepareStatement(REGISTRAR_FALHA)) {
            ps.setString(1, status.name());
            ps.setString(2, erro);
            ps.setLong(3, id);
            exigirUma(ps.executeUpdate(), id);
        } catch (SQLException e) {
            descartar();
            throw falha("registrar a falha de reprocesso da dead letter " + id, e);
        }
    }

    /** Fecha a conexão em silêncio. Idempotente; depois dele as operações falham. */
    @Override
    public synchronized void close() {
        fechado = true;
        descartar();
    }

    private static DeadLetter ler(ResultSet rs) throws SQLException {
        return new DeadLetter(rs.getLong("id"), rs.getString("canal"), rs.getObject("event_id", UUID.class),
                rs.getString("event_type"), rs.getString("entity_type"),
                StatusDeadLetter.valueOf(rs.getString("status")), rs.getString("erro"), rs.getInt("tentativas"),
                rs.getInt("reprocessos"), instante(rs, "criado_em"), instante(rs, "atualizado_em"),
                rs.getString("evento"));
    }

    private static Instant instante(ResultSet rs, String coluna) throws SQLException {
        OffsetDateTime valor = rs.getObject(coluna, OffsetDateTime.class);
        return valor == null ? null : valor.toInstant();
    }

    private static void exigirUma(int alteradas, long id) {
        if (alteradas != 1) {
            throw new DeadLetterException("Dead letter " + id + " não encontrada");
        }
    }

    /** A conexão reaproveitada, revalidada; abre outra se não houver ou se não servir mais. */
    private Connection conexao() {
        if (fechado) {
            throw new DeadLetterException("O repositório de dead letters já foi fechado");
        }
        if (conexao != null) {
            if (valida(conexao)) {
                return conexao;
            }
            LOG.log(System.Logger.Level.INFO, "Conexão com o PostgreSQL (dead_letter) inválida; abrindo outra");
            descartar();
        }
        Connection nova = conexoes.get();
        if (nova == null) {
            throw new DeadLetterException("O fornecedor de conexões devolveu null");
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
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar a conexão da dead_letter: " + e.getMessage());
        }
        conexao = null;
    }

    private static DeadLetterException falha(String acao, SQLException e) {
        return new DeadLetterException("Falha ao " + acao + " em integracao.dead_letter: " + e.getMessage(), e);
    }
}
