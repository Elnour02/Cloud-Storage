package elnour.server;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;

public class SessionService {

    private final ConcurrentHashMap<String, String> sessions;
    private final ConcurrentHashMap<String, String> users; 
    private final SecureRandom secureRand;

    public SessionService() {
        sessions = new ConcurrentHashMap<>();
        users = new ConcurrentHashMap<>();
        secureRand = new SecureRandom();
    }

    public synchronized String createSession(String username) {
        String oldSessionId = users.get(username);

        if (oldSessionId != null)
            invalidateSession(oldSessionId);

        byte[] bytes = new byte[32];
        secureRand.nextBytes(bytes);
        String sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        sessions.put(sessionId, username);
        users.put(username, sessionId);

        return sessionId;
    }

    public String getUsername(String sessionId) {
        if (sessionId == null)
            return null;

        String username = sessions.get(sessionId);

        if (username == null)
            return null;

        return username;
    }

    public synchronized void invalidateSession(String sessionId) {
        String username = sessions.remove(sessionId);

        if (username != null)
            users.remove(username, sessionId);
    }
    
}