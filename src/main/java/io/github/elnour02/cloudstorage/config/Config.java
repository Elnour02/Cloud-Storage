package io.github.elnour02.cloudstorage.config;

import java.nio.file.Path;
import java.util.Map;

// Every setting comes from an environment variable (see .env.example). Values are read on each call,
// and a missing or out-of-range variable throws so misconfiguration fails loudly instead of using a silent default.
// validate() reads every setting once, so Main can stop at startup rather than on the first request that needs one
public class Config {

    // Browsers cap a cookie's Max-Age at 400 days, so a longer session could never outlive its cookie
    private static final int MAX_COOKIE_AGE_SECONDS = 400 * 24 * 60 * 60;
    // Under a minute is almost certainly a unit mistake (minutes or hours written as seconds)
    private static final int MIN_COOKIE_AGE_SECONDS = 60;
    private static final long MAX_UPLOAD_FILE_SIZE_BYTES = 1024L * 1024 * 1024 * 1024;
    // The largest real JSON body is a rename with a 255-character name, about 1 KiB in UTF-8, so less than 4 KiB could
    // turn valid requests away. 16 MiB is far more than any of them needs, and the body is held in memory while parsed
    private static final int MIN_JSON_BODY_SIZE_BYTES = 4 * 1024;
    private static final int MAX_JSON_BODY_SIZE_BYTES = 16 * 1024 * 1024;

    private final Map<String, String> env;

    public Config() {
        this(System.getenv());
    }

    // For tests: read settings from the given map instead of the process environment
    Config(Map<String, String> env) {
        this.env = env;
    }

    // Reads every setting, so a missing or invalid one throws now
    public void validate() {
        getPort();
        getHttpsEnabled();
        getDatabaseUrl();
        getDatabaseUser();
        getDatabasePassword();
        getMaxConnections();
        getSessionCookieMaxAge();
        getPersistentCookieMaxAge();
        getStoragePath();
        getMaxUploadFileSize();
        getMaxJsonBodySize();
        getTrashRetentionDays();
    }

    public int getPort() {
        return getIntInRange("PORT", 1, 65535);
    }

    public boolean getHttpsEnabled() {
        String value = getRequired("HTTPS_ENABLED");
        // Boolean.parseBoolean reads anything but "true" as false, so a typo would silently turn HTTPS off
        if (value.equalsIgnoreCase("true"))
            return true;
        if (value.equalsIgnoreCase("false"))
            return false;

        throw new IllegalStateException("HTTPS_ENABLED must be true or false, but is \"" + value + "\"");
    }

    public String getDatabaseUrl() {
        return getRequired("DB_URL");
    }

    public String getDatabaseUser() {
        return getRequired("DB_USER");
    }

    public String getDatabasePassword() {
        return getRequired("DB_PASSWORD");
    }

    public int getMaxConnections() {
        return getIntInRange("MAX_CONNECTIONS", 1, 100_000);
    }

    public int getSessionCookieMaxAge() {
        return getIntInRange("SESSION_COOKIE_MAX_AGE", MIN_COOKIE_AGE_SECONDS, MAX_COOKIE_AGE_SECONDS);
    }

    public int getPersistentCookieMaxAge() {
        return getIntInRange("PERSISTENT_COOKIE_MAX_AGE", MIN_COOKIE_AGE_SECONDS, MAX_COOKIE_AGE_SECONDS);
    }

    public Path getStoragePath() {
        return Path.of(getRequired("STORAGE_PATH")).toAbsolutePath().normalize();
    }

    // In bytes. Capped at 1 TiB, which is far beyond any real upload limit, so a few extra digits are caught
    public long getMaxUploadFileSize() {
        return getLongInRange("MAX_UPLOAD_FILE_SIZE", 1, MAX_UPLOAD_FILE_SIZE_BYTES);
    }

    // In bytes: the largest JSON request body (logins, folder creation, renames) that is read
    public int getMaxJsonBodySize() {
        return getIntInRange("MAX_JSON_BODY_SIZE", MIN_JSON_BODY_SIZE_BYTES, MAX_JSON_BODY_SIZE_BYTES);
    }

    public int getTrashRetentionDays() {
        return getIntInRange("TRASH_RETENTION_DAYS", 1, 3650);
    }

    private String getRequired(String name) {
        String value = env.get(name);
        if (value == null || value.isEmpty())
            throw new IllegalStateException(name + " environment variable is not set or empty");

        return value;
    }

    private int getIntInRange(String name, int min, int max) {
        return (int) getLongInRange(name, min, max);
    }

    private long getLongInRange(String name, long min, long max) {
        String value = getRequired(name);

        long number;
        try {
            // Parsed as long even for int settings, so a value just past the int range gets the range message below
            number = Long.parseLong(value);
        }
        catch (NumberFormatException e) {
            throw new IllegalStateException(name + " must be a whole number between " + min + " and " + max + ", but is \"" + value + "\"");
        }

        if (number < min || number > max)
            throw new IllegalStateException(name + " must be between " + min + " and " + max + ", but is " + number);

        return number;
    }

}
