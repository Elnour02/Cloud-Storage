package elnour.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class Config {

    private Map<String, String> env;

    public Config() {
        loadEnv();
    }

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

    public int getMaxUploadFileSize() {
        String value = env.get("MAX_UPLOAD_FILE_SIZE");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("MAX_UPLOAD_FILE_SIZE environment variable is not set or empty");

        return Integer.parseInt(value);
    }

    private void loadEnv() {
        try {
            env = new HashMap<>();

            Path envFile = Path.of(".env");

            for (String line : Files.readAllLines(envFile)) {
                line = line.trim();

                if (line.isEmpty() || line.startsWith("#"))
                    continue;

                if (!line.contains("="))
                    continue;

                String[] parts = line.split("=", 2);

                String key = parts[0].trim();
                String value = parts[1].trim();

                env.put(key, value);
            }
        } 
        catch (IOException e) {
            System.out.println("Loading .env File Error: " + e);
        }
    }
    
}
