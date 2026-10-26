package elnour.session;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import elnour.database.Database;

public class SessionRepository {

    private final Database database;

    public SessionRepository(Database database) {
        this.database = database;
    }

    public void saveSession(Session session) throws SQLException {
        String sql = """
                INSERT INTO sessions (session_id, user_id, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE
                SET session_id = EXCLUDED.session_id,
                    created_at = EXCLUDED.created_at,
                    expires_at = EXCLUDED.expires_at
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, session.getSessionId());
            statement.setLong(2, session.getUserId());
            statement.setObject(3, session.getCreatedAt());
            statement.setObject(4, session.getExpiresAt());
            statement.executeUpdate();
        }
    }

    public String getUsernameBySessionId(String sessionId) throws SQLException {
        String sql = """
                SELECT users.username
                FROM sessions
                JOIN users ON users.id = sessions.user_id
                WHERE sessions.session_id = ?
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionId);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next())
                    return resultSet.getString("username");
            }
        }

        return null;
    }

    public void deleteSession(String sessionId) throws SQLException {
        String sql = "DELETE FROM sessions WHERE session_id = ?";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionId);
            statement.executeUpdate();
        }
    }

    public int deleteExpiredSessions() throws SQLException {
        String sql = "DELETE FROM sessions WHERE expires_at <= CURRENT_TIMESTAMP";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            return statement.executeUpdate();
        }
    }

}
