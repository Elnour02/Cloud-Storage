package elnour.session;

import java.time.OffsetDateTime;

public class Session {

    private final String sessionId;
    private final Long userId;
    private final OffsetDateTime createdAt;
    private final OffsetDateTime expiresAt;

    public Session(String sessionId, Long userId, OffsetDateTime createdAt, OffsetDateTime expiresAt) {
        this.sessionId = sessionId;
        this.userId = userId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String getSessionId() {
        return sessionId;
    }

    public Long getUserId() {
        return userId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

}
