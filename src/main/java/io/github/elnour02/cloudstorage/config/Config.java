package io.github.elnour02.cloudstorage.config;

import java.nio.file.Path;
import java.util.Map;

public class Config {

    private final Map<String, String> env = System.getenv();

    public int getPort() {
        String value = env.get("PORT");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("PORT environment variable is not set or empty");
        
        return Integer.parseInt(value);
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

    public int getMinWorkers() {
        String value = env.get("MIN_WORKERS");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("MIN_WORKERS environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getWorkersPerProcessor() {
        String value = env.get("WORKERS_PER_PROCESSOR");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("WORKERS_PER_PROCESSOR environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getQueueCapacity() {
        String value = env.get("QUEUE_CAPACITY");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("QUEUE_CAPACITY environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getDbMaxPoolSize() {
        String value = env.get("DB_MAX_POOL_SIZE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("DB_MAX_POOL_SIZE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getDbMinIdle() {
        String value = env.get("DB_MIN_IDLE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("DB_MIN_IDLE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getPersistentCookieMaxAge() {
        String value = env.get("PERSISTENT_COOKIE_MAX_AGE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("PERSISTENT_COOKIE_MAX_AGE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public int getSessionCookieMaxAge() {
        String value = env.get("SESSION_COOKIE_MAX_AGE");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("SESSION_COOKIE_MAX_AGE environment variable is not set or empty");
        
        return Integer.parseInt(value);
    }

    public Path getStoragePath() {
        String value = env.get("STORAGE_PATH");
        if (value == null || value.isEmpty()) 
            throw new IllegalStateException("STORAGE_PATH environment variable is not set or empty");

        return Path.of(value).toAbsolutePath().normalize();
    }

    public Path getThumbnailPath() {
        String value = env.get("THUMBNAIL_PATH");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("THUMBNAIL_PATH environment variable is not set or empty");

        return Path.of(value).toAbsolutePath().normalize();
    }

    public int getMaxUploadFileSize() {
        String value = env.get("MAX_UPLOAD_FILE_SIZE");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("MAX_UPLOAD_FILE_SIZE environment variable is not set or empty");

        return Integer.parseInt(value);
    }

}
