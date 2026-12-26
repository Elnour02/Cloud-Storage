package io.github.elnour02.cloudstorage.config;

import java.nio.file.Path;
import java.util.Map;

// Every setting comes from an environment variable (see .env.example). Values are read on each call,
// and a missing variable throws so misconfiguration fails loudly instead of using a silent default
public class Config {

    private final Map<String, String> env = System.getenv();

    public int getPort() {
        String value = env.get("PORT");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("PORT environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public boolean getHttpsEnabled() {
        String value = env.get("HTTPS_ENABLED");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("HTTPS_ENABLED environment variable is not set or empty");

        return Boolean.parseBoolean(value);
    }

    public String getDatabaseUrl() {
        String value = env.get("DB_URL");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("DB_URL environment variable is not set or empty");

        return value;
    }

    public String getDatabaseUser() {
        String value = env.get("DB_USER");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("DB_USER environment variable is not set or empty");

        return value;
    }

    public String getDatabasePassword() {
        String value = env.get("DB_PASSWORD");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("DB_PASSWORD environment variable is not set or empty");

        return value;
    }

    public int getMaxConnections() {
        String value = env.get("MAX_CONNECTIONS");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("MAX_CONNECTIONS environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getSessionCookieMaxAge() {
        String value = env.get("SESSION_COOKIE_MAX_AGE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("SESSION_COOKIE_MAX_AGE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getPersistentCookieMaxAge() {
        String value = env.get("PERSISTENT_COOKIE_MAX_AGE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("PERSISTENT_COOKIE_MAX_AGE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public Path getStoragePath() {
        String value = env.get("STORAGE_PATH");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("STORAGE_PATH environment variable is not set or empty");

        return Path.of(value).toAbsolutePath().normalize();
    }

    public int getMaxUploadFileSize() {
        String value = env.get("MAX_UPLOAD_FILE_SIZE");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("MAX_UPLOAD_FILE_SIZE environment variable is not set or empty");

        return Integer.parseInt(value);
    }

}
