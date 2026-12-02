package io.github.elnour02.cloudstorage.session;

import java.time.OffsetDateTime;

public class Session {

    private final String sessionIdHash;
    private final Long userId;
    private final OffsetDateTime createdAt;
    private final OffsetDateTime expiresAt;

    public Session(String sessionIdHash, Long userId, OffsetDateTime createdAt, OffsetDateTime expiresAt) {
        this.sessionIdHash = sessionIdHash;
        this.userId = userId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String getSessionIdHash() {
        return sessionIdHash;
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
