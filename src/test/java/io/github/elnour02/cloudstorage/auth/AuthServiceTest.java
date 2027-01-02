package io.github.elnour02.cloudstorage.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.github.elnour02.cloudstorage.auth.AuthService.AuthResult;
import io.github.elnour02.cloudstorage.user.User;
import io.github.elnour02.cloudstorage.user.UserRepository;

class AuthServiceTest {

    private UserRepository userRepository;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        authService = new AuthService(userRepository);
    }

    @Test
    void loginRejectsInvalidUsernamesAndPasswordsWithoutLookup() throws SQLException {
        String[] invalidUsernames = {null, "", "ab", "has space", "x".repeat(21)};
        String[] invalidPasswords = {null, "", "1234567", "x".repeat(65)};

        for (String username : invalidUsernames)
            assertEquals(AuthResult.INVALID_INPUT, authService.login(username, "validpass"));
    
        for (String password : invalidPasswords)
            assertEquals(AuthResult.INVALID_INPUT, authService.login("validuser", password));
        
        verifyNoInteractions(userRepository);
    }

    @Test
    void loginAcceptsUsernameAndPasswordLengthBoundaries() throws SQLException {
        when(userRepository.getUserByUsername(anyString())).thenReturn(null);

        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("abc", "x".repeat(8)));
        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("u".repeat(20), "x".repeat(64)));
        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("u".repeat(20), "x".repeat(8)));

        verify(userRepository, org.mockito.Mockito.times(3)).getUserByUsername(anyString());
    }

    @Test
    void loginCountsPasswordCharactersByUnicodeCodePoint() throws SQLException {
        when(userRepository.getUserByUsername("alice")).thenReturn(null);

        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("alice", "💪".repeat(64)));
        assertEquals(AuthResult.INVALID_INPUT, authService.login("alice", "💪".repeat(65)));

        verify(userRepository).getUserByUsername("alice");
    }
    
    @Test
    void loginReturnsInvalidCredentialsForUnknownUser() throws SQLException {
        when(userRepository.getUserByUsername("missing")).thenReturn(null);

        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("missing", "password1"));
    }

    @Test
    void loginForUnknownUserStillRunsOneArgon2HashLikeAWrongPassword() throws SQLException {
        User alice = new User(1L, "alice", validHash("password1"), OffsetDateTime.now());
        AuthService spied = org.mockito.Mockito.spy(authService);
        when(userRepository.getUserByUsername("missing")).thenReturn(null);
        when(userRepository.getUserByUsername("alice")).thenReturn(alice);

        assertEquals(AuthResult.INVALID_CREDENTIALS, spied.login("missing", "password1"));
        verify(spied, org.mockito.Mockito.times(1)).generateArgon2Hash(org.mockito.ArgumentMatchers.eq("password1"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());

        // A wrong password for an existing user does the same amount of hashing
        org.mockito.Mockito.clearInvocations(spied);
        assertEquals(AuthResult.INVALID_CREDENTIALS, spied.login("alice", "wrongpass1"));
        verify(spied, org.mockito.Mockito.times(1)).generateArgon2Hash(org.mockito.ArgumentMatchers.eq("wrongpass1"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void loginReturnsInvalidCredentialsForIncorrectPassword() throws SQLException {
        String encodedHash = validHash("different-password");
        User user = new User(1L, "alice", encodedHash, OffsetDateTime.now());
        when(userRepository.getUserByUsername("alice")).thenReturn(user);

        assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("alice", "password1"));
    }

    @Test
    void loginReturnsSuccessForCorrectPassword() throws SQLException {
        String encodedHash = validHash("password1");
        User user = new User(1L, "alice", encodedHash, OffsetDateTime.now());
        when(userRepository.getUserByUsername("alice")).thenReturn(user);

        assertEquals(AuthResult.SUCCESS, authService.login("alice", "password1"));
    }

    @Test
    void loginRejectsMalformedStoredHashes() throws SQLException {
        String[] malformedHashes = {
                null,
                "",
                "bcrypt$v=19$m=65536,t=3,p=1$AAAA$AAAA",
                "argon2id$v=19$m=65536,t=3,p=1$not-base64!$AAAA",
                "argon2id$v=19$m=65536,t=3,p=1$AAAA$AAAA"
        };

        for (String hash : malformedHashes) {
            User user = new User(1L, "alice", hash, OffsetDateTime.now());
            when(userRepository.getUserByUsername("alice")).thenReturn(user);
            assertEquals(AuthResult.INVALID_CREDENTIALS, authService.login("alice", "password1"));
        }
    }

    @Test
    void registerRejectsInvalidInputWithoutInsertingUser() throws SQLException {
        assertEquals(AuthResult.INVALID_INPUT, authService.register("bad name", "password1", "password1"));
        assertEquals(AuthResult.INVALID_INPUT, authService.register("alice", "short", "short"));
        assertEquals(AuthResult.INVALID_INPUT, authService.register("alice", "password1", "password2"));

        verify(userRepository, never()).insertUser(anyString(), anyString());
    }

    @Test
    void registerStoresValidArgon2idHash() throws SQLException {
        assertEquals(AuthResult.SUCCESS, authService.register("alice", "password1", "password1"));

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userRepository).insertUser(org.mockito.ArgumentMatchers.eq("alice"), hashCaptor.capture());

        String[] parts = hashCaptor.getValue().split("\\$", -1);
        assertEquals(5, parts.length);
        assertEquals("argon2id", parts[0]);
        assertEquals("v=19", parts[1]);
        assertEquals("m=65536,t=3,p=1", parts[2]);

        byte[] salt = Base64.getDecoder().decode(parts[3]);
        byte[] hash = Base64.getDecoder().decode(parts[4]);
        assertEquals(16, salt.length);
        assertEquals(32, hash.length);
    }

    @Test
    void registerUsesDifferentSaltAndHashForSamePassword() throws SQLException {
        authService.register("alice", "password1", "password1");
        authService.register("bob", "password1", "password1");

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userRepository, org.mockito.Mockito.times(2)).insertUser(anyString(), hashCaptor.capture());

        assertEquals(2, hashCaptor.getAllValues().size());
        assertNotEquals(hashCaptor.getAllValues().get(0), hashCaptor.getAllValues().get(1));

        String[] first = hashCaptor.getAllValues().get(0).split("\\$", -1);
        String[] second = hashCaptor.getAllValues().get(1).split("\\$", -1);
        assertNotEquals(first[3], second[3]);
    }

    @Test
    void registerReturnsUsernameAlreadyExistsForDuplicateSqlState() throws SQLException {
        SQLException duplicate = new SQLException("duplicate username", "23505");
        doThrow(duplicate).when(userRepository).insertUser(anyString(), anyString());

        assertEquals(AuthResult.USERNAME_ALREADY_EXISTS, authService.register("alice", "password1", "password1"));
    }

    @Test
    void registerRethrowsUnexpectedDatabaseError() throws SQLException {
        SQLException databaseError = new SQLException("database unavailable", "08006");
        doThrow(databaseError).when(userRepository).insertUser(anyString(), anyString());

        SQLException thrown = assertThrows(SQLException.class, () -> authService.register("alice", "password1", "password1"));
        assertEquals(databaseError, thrown);
    }

    // Produces a real stored hash by registering through a separate AuthService
    private String validHash(String password) throws SQLException {
        AuthService hasher = new AuthService(userRepository);
        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);

        hasher.register("hash-user", password, password);
        verify(userRepository).insertUser(org.mockito.ArgumentMatchers.eq("hash-user"), hashCaptor.capture());
        return hashCaptor.getValue();
    }
    
}
