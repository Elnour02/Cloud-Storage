package elnour.session;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;

import elnour.auth.HashService;
import elnour.config.Config;
import elnour.user.UserRepository;

public class SessionService {

    private final SessionRepository sessionRepo;
    private final UserRepository userRepo;
    private final Config config;
    private final HashService hashServe;
    private final SecureRandom secureRand;

    public SessionService(SessionRepository sessionRepository, UserRepository userRepository, Config config, HashService hashService) {
        this.sessionRepo = sessionRepository;
        this.userRepo = userRepository;
        this.config = config;
        this.hashServe = hashService;
        secureRand = new SecureRandom();
    }

     public String getUsername(String sessionId) throws SQLException {
        if (sessionId == null)
            return null;

        return sessionRepo.getUsernameBySessionIdHash(hashServe.hashSessionId(sessionId));
    }

    public String createSession(String username, boolean isPersistent) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);

        byte[] bytes = new byte[32];
        secureRand.nextBytes(bytes);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        OffsetDateTime createdAt = OffsetDateTime.now();
        int maxAge = isPersistent ? config.getPersistentCookieMaxAge() : config.getSessionCookieMaxAge();
        
        Session session = new Session(hashServe.hashSessionId(sessionId), userId, createdAt, createdAt.plusSeconds(maxAge));
        sessionRepo.saveSession(session);

        return sessionId;
    }

    public int deleteExpiredSessions() throws SQLException {
        return sessionRepo.deleteExpiredSessions();
    }

}