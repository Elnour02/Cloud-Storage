package io.github.elnour02.cloudstorage.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.user.UserRepository;

class SessionServiceTest {

    private SessionRepository sessionRepository;
    private UserRepository userRepository;
    private Config config;
    private SessionService sessionService;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(SessionRepository.class);
        userRepository = mock(UserRepository.class);
        config = mock(Config.class);
        sessionService = new SessionService(sessionRepository, userRepository, config);
    }

    @Test
    void validateSessionReturnsFalseForNullWithoutRepositoryLookup() throws Exception {
        assertFalse(sessionService.validateSession(null));

        verifyNoInteractions(sessionRepository);
    }

    @Test
    void validateSessionReturnsWhetherSessionHashHasAUsername() throws Exception {
        when(sessionRepository.getUsernameBySessionIdHash(sha256("valid-token"))).thenReturn("alice");
        when(sessionRepository.getUsernameBySessionIdHash(sha256("missing-token"))).thenReturn(null);

        assertTrue(sessionService.validateSession("valid-token"));
        assertFalse(sessionService.validateSession("missing-token"));

        verify(sessionRepository).getUsernameBySessionIdHash(sha256("valid-token"));
        verify(sessionRepository).getUsernameBySessionIdHash(sha256("missing-token"));
    }

    @Test
    void getUsernameLooksUpSessionBySha256Hash() throws Exception {
        String sessionId = "raw-session-token";
        String expectedUsername = "alice";
        when(sessionRepository.getUsernameBySessionIdHash(sha256(sessionId))).thenReturn(expectedUsername);

        assertEquals(expectedUsername, sessionService.getUsername(sessionId));

        verify(sessionRepository).getUsernameBySessionIdHash(sha256(sessionId));
    }

    @Test
    void createSessionReturnsNullAndDoesNotSaveWhenUserDoesNotExist() throws Exception {
        when(userRepository.getUserIdByUsername("missing")).thenReturn(null);

        assertNull(sessionService.createSession("missing", true));

        verify(sessionRepository, never()).saveSession(any());
        verifyNoInteractions(config);
    }

    @Test
    void createPersistentSessionReturnsRawTokenAndSavesOnlyItsHash() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(config.getPersistentCookieMaxAge()).thenReturn(3600);

        String sessionId = sessionService.createSession("alice", true);

        assertCreatedSession(sessionId, 42L, 3600);
        verify(config).getPersistentCookieMaxAge();
        verify(config, never()).getSessionCookieMaxAge();
    }

    @Test
    void createSessionUsesSessionCookieAgeWhenNotPersistent() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(config.getSessionCookieMaxAge()).thenReturn(900);

        String sessionId = sessionService.createSession("alice", false);

        assertCreatedSession(sessionId, 42L, 900);
        verify(config).getSessionCookieMaxAge();
        verify(config, never()).getPersistentCookieMaxAge();
    }

    @Test
    void deleteExpiredSessionsDelegatesToRepository() throws Exception {
        when(sessionRepository.deleteExpiredSessions()).thenReturn(3);

        assertEquals(3, sessionService.deleteExpiredSessions());

        verify(sessionRepository).deleteExpiredSessions();
    }

    @Test
    void logoutDeletesEverySessionForTheCurrentUser() throws Exception {
        when(sessionRepository.getUsernameBySessionIdHash(sha256("raw-session-token"))).thenReturn("alice");
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(sessionRepository.deleteSessionsByUserId(42L)).thenReturn(3);

        assertEquals(3, sessionService.logout("raw-session-token"));

        verify(sessionRepository).deleteSessionsByUserId(42L);
    }

    @Test
    void logoutReturnsZeroForMissingSessionWithoutDeletingSessions() throws Exception {
        when(sessionRepository.getUsernameBySessionIdHash(sha256("missing-token"))).thenReturn(null);

        assertEquals(0, sessionService.logout("missing-token"));

        verify(sessionRepository, never()).deleteSessionsByUserId(any());
        verifyNoInteractions(userRepository);
    }

    private void assertCreatedSession(String sessionId, long expectedUserId, int expectedMaxAge) throws Exception {
        assertNotNull(sessionId);
        assertTrue(sessionId.matches("[A-Za-z0-9_-]{43}"));

        ArgumentCaptor<Session> sessionCaptor = ArgumentCaptor.forClass(Session.class);
        verify(sessionRepository).saveSession(sessionCaptor.capture());
        Session savedSession = sessionCaptor.getValue();

        assertEquals(expectedUserId, savedSession.getUserId());
        assertEquals(sha256(sessionId), savedSession.getSessionIdHash());
        assertNotEquals(sessionId, savedSession.getSessionIdHash());
        assertNotNull(savedSession.getCreatedAt());
        assertEquals(savedSession.getCreatedAt().plusSeconds(expectedMaxAge), savedSession.getExpiresAt());
    }

    private static String sha256(String value) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }
    
}
