package io.github.elnour02.cloudstorage.auth;

import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryLong;
import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.elnour02.cloudstorage.auth.AuthService.AuthResult;
import io.github.elnour02.cloudstorage.testsupport.DatabaseIntegrationTest;
import io.github.elnour02.cloudstorage.user.UserRepository;

// Registration and login with real password hashes stored in a real database; see DatabaseIntegrationTest
class AuthServiceIntegrationTest extends DatabaseIntegrationTest {

    static final String PASSWORD = "correct horse battery";

    AuthService auth;

    @BeforeEach
    void setUp() {
        auth = new AuthService(new UserRepository(database));
    }

    @Test
    void registeredUserCanLogInWithTheirPasswordOnly() throws Exception {
        assertEquals(AuthResult.SUCCESS, auth.register("alice", PASSWORD, PASSWORD));

        assertEquals(AuthResult.SUCCESS, auth.login("alice", PASSWORD));
        assertEquals(AuthResult.INVALID_CREDENTIALS, auth.login("alice", "wrong password"));
        assertEquals(AuthResult.INVALID_CREDENTIALS, auth.login("bob", PASSWORD));
    }

    @Test
    void storedHashFitsTheColumnAndIsNotThePassword() throws Exception {
        // The longest allowed password, 64 characters of 4 bytes each
        String longPassword = "😀".repeat(64);
        assertEquals(AuthResult.SUCCESS, auth.register("alice", longPassword, longPassword));

        String hash = queryString("SELECT password_hash FROM users WHERE username = 'alice'");
        assertTrue(hash.startsWith("argon2id$"));
        assertFalse(hash.contains(longPassword));
        assertEquals(AuthResult.SUCCESS, auth.login("alice", longPassword));
    }

    @Test
    void registeringATakenUsernameFailsAndKeepsTheFirstAccount() throws Exception {
        assertEquals(AuthResult.SUCCESS, auth.register("alice", PASSWORD, PASSWORD));

        assertEquals(AuthResult.USERNAME_ALREADY_EXISTS, auth.register("alice", "another password", "another password"));
        assertEquals(1, queryLong("SELECT COUNT(*) FROM users"));
        assertEquals(AuthResult.SUCCESS, auth.login("alice", PASSWORD));
    }

    @Test
    void invalidRegistrationStoresNothing() throws Exception {
        assertEquals(AuthResult.INVALID_INPUT, auth.register("al", PASSWORD, PASSWORD));
        assertEquals(AuthResult.INVALID_INPUT, auth.register("alice", PASSWORD, "different password"));

        assertEquals(0, queryLong("SELECT COUNT(*) FROM users"));
    }

    @Test
    void longestAllowedUsernameIsStored() throws Exception {
        // 20 letters outside ASCII: the server's limit and the database column both count characters
        String name = "Å".repeat(20);
        assertEquals(AuthResult.SUCCESS, auth.register(name, PASSWORD, PASSWORD));
        assertEquals(AuthResult.SUCCESS, auth.login(name, PASSWORD));
    }

}
