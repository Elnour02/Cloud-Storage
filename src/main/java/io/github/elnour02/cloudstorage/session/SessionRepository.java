package io.github.elnour02.cloudstorage.session;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import io.github.elnour02.cloudstorage.database.Database;

public class SessionRepository {

    private final Database database;

    public SessionRepository(Database database) {
        this.database = database;
    }

    public void saveSession(Session session) throws SQLException {
        String sql = """
                INSERT INTO sessions (session_id_hash, user_id, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, session.getSessionIdHash());
            statement.setLong(2, session.getUserId());
            statement.setObject(3, session.getCreatedAt());
            statement.setObject(4, session.getExpiresAt());
            statement.executeUpdate();
        }
    }

    public String getUsernameBySessionIdHash(String sessionIdHash) throws SQLException {
        // Expired sessions are only deleted by the daily cleanup, so the lookup must skip them itself
        String sql = """
                SELECT users.username
                FROM sessions
                JOIN users ON users.id = sessions.user_id
                WHERE sessions.session_id_hash = ? AND sessions.expires_at > CURRENT_TIMESTAMP
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, sessionIdHash);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next())
                    return resultSet.getString("username");
            }
        }

        return null;
    }

    public int deleteExpiredSessions() throws SQLException {
        String sql = "DELETE FROM sessions WHERE expires_at <= CURRENT_TIMESTAMP";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            return statement.executeUpdate();
        }
    }

    public int deleteSessionsByUserId(Long userId) throws SQLException {
        String sql = "DELETE FROM sessions WHERE user_id = ?";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            return statement.executeUpdate();
        }
    }

}
