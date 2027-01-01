package io.github.elnour02.cloudstorage.session;

import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.execute;
import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryLong;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.testsupport.DatabaseIntegrationTest;
import io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase;
import io.github.elnour02.cloudstorage.user.UserRepository;

// Sessions against a real database; see DatabaseIntegrationTest
class SessionServiceIntegrationTest extends DatabaseIntegrationTest {

    static final int SESSION_MAX_AGE = 3600;
    static final int PERSISTENT_MAX_AGE = 30 * 24 * 3600;

    SessionService sessions;
    long aliceId;

    @BeforeEach
    void setUp() throws Exception {
        Config config = mock(Config.class);
        when(config.getSessionCookieMaxAge()).thenReturn(SESSION_MAX_AGE);
        when(config.getPersistentCookieMaxAge()).thenReturn(PERSISTENT_MAX_AGE);
        sessions = new SessionService(new SessionRepository(database), new UserRepository(database), config);
        aliceId = PostgresTestDatabase.createUser("alice");
    }

    @Test
    void createdSessionIdentifiesItsUser() throws Exception {
        String sessionId = sessions.createSession("alice", false);

        assertEquals("alice", sessions.getUsername(sessionId));
        assertTrue(sessions.validateSession(sessionId));
        assertFalse(sessions.validateSession("not-a-session"));
        assertFalse(sessions.validateSession(null));
    }

    @Test
    void onlyTheHashOfTheSessionIdIsStored() throws Exception {
        String sessionId = sessions.createSession("alice", false);

        assertEquals(0, queryLong("SELECT COUNT(*) FROM sessions WHERE session_id_hash = ?", sessionId));
        assertEquals(1, queryLong("SELECT COUNT(*) FROM sessions WHERE user_id = ?", aliceId));
    }

    @Test
    void rememberMeSessionsLastLonger() throws Exception {
        sessions.createSession("alice", false);
        sessions.createSession("alice", true);

        // Seconds from creation to expiry, shortest first
        long shortest = queryLong("SELECT MIN(EXTRACT(EPOCH FROM expires_at - created_at))::BIGINT FROM sessions");
        long longest = queryLong("SELECT MAX(EXTRACT(EPOCH FROM expires_at - created_at))::BIGINT FROM sessions");
        assertEquals(SESSION_MAX_AGE, shortest);
        assertEquals(PERSISTENT_MAX_AGE, longest);
    }

    @Test
    void sessionForAnUnknownUserIsNotCreated() throws Exception {
        assertNull(sessions.createSession("nobody", false));
        assertEquals(0, queryLong("SELECT COUNT(*) FROM sessions"));
    }

    @Test
    void anExpiredSessionIsRejectedBeforeTheCleanupDeletesIt() throws Exception {
        String session = sessions.createSession("alice", false);
        execute("UPDATE sessions SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 minute'");

        assertNull(sessions.getUsername(session));
        assertFalse(sessions.validateSession(session));
    }

    @Test
    void cleanupDeletesOnlyExpiredSessions() throws Exception {
        String expired = sessions.createSession("alice", false);
        String current = sessions.createSession("alice", false);
        execute("UPDATE sessions SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 minute' "
                + "WHERE session_id_hash = (SELECT session_id_hash FROM sessions ORDER BY created_at LIMIT 1)");
        assertNotEquals(expired, current);

        assertEquals(1, sessions.deleteExpiredSessions());

        assertEquals(1, queryLong("SELECT COUNT(*) FROM sessions"));
        assertEquals("alice", sessions.getUsername(current));
    }

    @Test
    void logoutEndsEveryOneOfTheUsersSessionsButNoOneElses() throws Exception {
        PostgresTestDatabase.createUser("bob");
        String laptop = sessions.createSession("alice", false);
        String phone = sessions.createSession("alice", true);
        String bob = sessions.createSession("bob", false);

        assertEquals(2, sessions.logout(laptop));

        assertNull(sessions.getUsername(laptop));
        assertNull(sessions.getUsername(phone));
        assertEquals("bob", sessions.getUsername(bob));
    }

    @Test
    void deletingAUserDeletesTheirSessions() throws Exception {
        String sessionId = sessions.createSession("alice", false);

        execute("DELETE FROM users WHERE id = ?", aliceId);

        assertNull(sessions.getUsername(sessionId));
        assertEquals(0, queryLong("SELECT COUNT(*) FROM sessions"));
    }

}
