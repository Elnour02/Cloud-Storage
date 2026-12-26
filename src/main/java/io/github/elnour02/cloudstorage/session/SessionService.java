package io.github.elnour02.cloudstorage.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.user.UserRepository;

public class SessionService {

    private final SessionRepository sessionRepo;
    private final UserRepository userRepo;
    private final Config config;
    private final SecureRandom secureRand;

    public SessionService(SessionRepository sessionRepository, UserRepository userRepository, Config config) {
        this.sessionRepo = sessionRepository;
        this.userRepo = userRepository;
        this.config = config;
        secureRand = new SecureRandom();
    }

    public Boolean validateSession(String sessionId) throws SQLException {
        if (sessionId == null) 
            return false;

        return getUsername(sessionId) != null ? true : false;
    } 

     public String getUsername(String sessionId) throws SQLException {
        return sessionRepo.getUsernameBySessionIdHash(hashSessionId(sessionId));
    }

    public String createSession(String username, boolean isPersistent) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        // 256 random bits, URL-safe Base64 encoded so the value can go straight into a cookie
        byte[] bytes = new byte[32];
        secureRand.nextBytes(bytes);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        OffsetDateTime createdAt = OffsetDateTime.now();
        int maxAge = isPersistent ? config.getPersistentCookieMaxAge() : config.getSessionCookieMaxAge();
        
        Session session = new Session(hashSessionId(sessionId), userId, createdAt, createdAt.plusSeconds(maxAge));
        sessionRepo.saveSession(session);

        return sessionId;
    }

    public int deleteExpiredSessions() throws SQLException {
        return sessionRepo.deleteExpiredSessions();
    }

    // Ends every session of the user (all devices), not only the one making the request
    public int logout(String sessionId) throws SQLException {
        if (sessionId == null)
            return 0;

        String username = getUsername(sessionId);
        if (username == null)
            return 0;

        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return 0;

        return sessionRepo.deleteSessionsByUserId(userId);
    }

    // Session IDs are already high-entropy random values, so a fast unsalted SHA-256 is enough here;
    // storing only the hash means leaked database rows cannot be used as session cookies
    private String hashSessionId(String sessionId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    } 

}