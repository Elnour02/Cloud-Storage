package io.github.elnour02.cloudstorage.user;

import java.time.OffsetDateTime;

public class User {

    private long id;
    private String username;
    private String passwordHash;
    private OffsetDateTime createdAt;

    public User(long id, String username, String passwordHash, OffsetDateTime createdAt) {
        this.id = id;
        this.username = username;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
    }

    public long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
    
}
