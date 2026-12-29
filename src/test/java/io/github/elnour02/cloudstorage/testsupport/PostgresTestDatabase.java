package io.github.elnour02.cloudstorage.testsupport;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.database.Database;
import io.github.elnour02.cloudstorage.user.UserRepository;

// A real PostgreSQL for integration tests, started once per test run and shared by every test class.
// The schema comes from postgres/schema.sql, loaded the same way postgres/Dockerfile loads it, so the tests
// always run against the current schema. Testcontainers removes the container when the test run ends
public final class PostgresTestDatabase {

    private static PostgreSQLContainer container;
    private static Database database;
    private static RuntimeException startFailure;

    private PostgresTestDatabase() {}

    // Call first in an integration test class: skips its tests, instead of failing them, when Docker is not running
    public static synchronized Database start() {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is not available");

        // A failed start is reported to every test class without trying again, which takes a minute each time
        if (startFailure != null)
            throw startFailure;

        if (database == null) {
            // Created and configured in separate statements: the with... methods return the same container, but
            // the compiler cannot know that and warns about a container that is never closed
            container = new PostgreSQLContainer("postgres:17");
            // Readable by everyone, like the Dockerfile's --chmod=0644: the copy otherwise keeps the host file's
            // permissions, and postgres cannot read a file only its owner may read
            container.withCopyFileToContainer(
                    MountableFile.forHostPath("postgres/schema.sql", 0644),
                    "/docker-entrypoint-initdb.d/001-schema.sql");
            try {
                container.start();
            }
            catch (RuntimeException e) {
                container.close();
                startFailure = e;
                throw e;
            }

            Config config = mock(Config.class);
            when(config.getDatabaseUrl()).thenReturn(container.getJdbcUrl());
            when(config.getDatabaseUser()).thenReturn(container.getUsername());
            when(config.getDatabasePassword()).thenReturn(container.getPassword());
            database = new Database(config);

            // Both stay open for the whole test run, which has no "after all test classes" step, so they are
            // closed when the JVM exits
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                database.close();
                container.close();
            }));
        }
        return database;
    }

    // Empties every table, so each test starts from a fresh database. Deleting the users cascades to their
    // files, sessions and permissions; RESTART IDENTITY makes ids start from 1 again
    public static void reset() throws SQLException {
        try (Connection connection = database.getConnection();
            Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE users RESTART IDENTITY CASCADE");
        }
    }

    // Creates a user (the database trigger also creates their root folder) and returns the user's id
    public static long createUser(String username) throws SQLException {
        UserRepository users = new UserRepository(database);
        users.insertUser(username, "not-a-real-hash");
        return users.getUserIdByUsername(username);
    }

    // For checks that are clearest as plain SQL, such as a row's column or a count. Returns null when the
    // query yields no row
    public static Long queryLong(String sql, Object... parameters) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next())
                    return null;
                long value = resultSet.getLong(1);
                return resultSet.wasNull() ? null : value;
            }
        }
    }

    public static String queryString(String sql, Object... parameters) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    public static void execute(String sql, Object... parameters) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++)
                statement.setObject(i + 1, parameters[i]);
            statement.execute();
        }
    }

}
