package elnour.session;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;

import elnour.config.Config;
import elnour.user.UserRepository;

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

     public String getUsername(String sessionId) throws SQLException {
        if (sessionId == null)
            return null;

        return sessionRepo.getUsernameBySessionId(sessionId);
    }

    public String createSession(String username, boolean persistent) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);

        byte[] bytes = new byte[32];
        secureRand.nextBytes(bytes);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        OffsetDateTime createdAt = OffsetDateTime.now();
        int maxAge = persistent ? config.getPersistentCookieMaxAge() : config.getSessionCookieMaxAge();
        Session session = new Session(sessionId, userId, createdAt, createdAt.plusSeconds(maxAge));
        sessionRepo.saveSession(session);

        return sessionId;
    }

    public void invalidateSession(String sessionId) throws SQLException {
        if (sessionId != null)
            sessionRepo.deleteSession(sessionId);
    }

    public int deleteExpiredSessions() throws SQLException {
        return sessionRepo.deleteExpiredSessions();
    }

}