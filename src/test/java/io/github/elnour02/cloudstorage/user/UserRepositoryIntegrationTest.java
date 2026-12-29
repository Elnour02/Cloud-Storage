package io.github.elnour02.cloudstorage.user;

import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryLong;
import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.elnour02.cloudstorage.testsupport.DatabaseIntegrationTest;

// UserRepository and the schema's user rules against a real database; see DatabaseIntegrationTest
class UserRepositoryIntegrationTest extends DatabaseIntegrationTest {

    UserRepository users;

    @BeforeEach
    void setUp() {
        users = new UserRepository(database);
    }

    @Test
    void insertedUserCanBeReadBack() throws Exception {
        users.insertUser("alice", "hash");

        User user = users.getUserByUsername("alice");
        assertEquals("alice", user.getUsername());
        assertEquals("hash", user.getPasswordHash());
        assertNotNull(user.getCreatedAt());
        assertEquals(Long.valueOf(user.getId()), users.getUserIdByUsername("alice"));
    }

    @Test
    void unknownUserIsNull() throws Exception {
        assertNull(users.getUserByUsername("nobody"));
        assertNull(users.getUserIdByUsername("nobody"));
    }

    @Test
    void newUserGetsARootFolderNamedAfterThem() throws Exception {
        users.insertUser("alice", "hash");
        long id = users.getUserIdByUsername("alice");

        assertEquals(1, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND parent_id IS NULL AND is_directory", id));
        assertEquals("alice", queryString("SELECT name FROM files WHERE owner_id = ? AND parent_id IS NULL", id));
    }

    @Test
    void duplicateUsernameIsAUniqueViolationAndCreatesNoSecondRootFolder() throws Exception {
        users.insertUser("alice", "hash");

        SQLException error = assertThrows(SQLException.class, () -> users.insertUser("alice", "other"));
        // AuthService turns this state into "Username already exists"
        assertEquals("23505", error.getSQLState());
        assertEquals(1, queryLong("SELECT COUNT(*) FROM files WHERE parent_id IS NULL"));
    }

    @Test
    void usernameLimitCountsCharactersNotBytes() throws Exception {
        // 20 characters, 40 bytes in UTF-8: fits the VARCHAR(20) column, which counts characters
        String name = "ö".repeat(20);
        users.insertUser(name, "hash");
        assertNotNull(users.getUserIdByUsername(name));

        assertThrows(SQLException.class, () -> users.insertUser("ö".repeat(21), "hash"));
    }

}
