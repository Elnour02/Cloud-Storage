package io.github.elnour02.cloudstorage.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

class ConfigTest {

    // The values from .env.example
    private static Map<String, String> validEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("PORT", "8080");
        env.put("HTTPS_ENABLED", "true");
        env.put("DB_URL", "jdbc:postgresql://postgres:5432/cloud_storage");
        env.put("DB_USER", "user");
        env.put("DB_PASSWORD", "password");
        env.put("MAX_CONNECTIONS", "1000");
        env.put("SESSION_COOKIE_MAX_AGE", "86400");
        env.put("PERSISTENT_COOKIE_MAX_AGE", "7776000");
        env.put("STORAGE_PATH", "/app/storage");
        env.put("MAX_UPLOAD_FILE_SIZE", "524288000");
        env.put("MAX_JSON_BODY_SIZE", "65536");
        env.put("TRASH_RETENTION_DAYS", "30");
        return env;
    }

    private static Config configWith(String name, String value) {
        Map<String, String> env = validEnv();
        env.put(name, value);
        return new Config(env);
    }

    private static void assertRejected(String name, String value, Function<Config, Object> getter) {
        Config config = configWith(name, value);
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> getter.apply(config));
        assertTrue(error.getMessage().startsWith(name), error.getMessage());
        assertThrows(IllegalStateException.class, config::validate);
    }

    @Test
    void validateAcceptsTheExampleSettings() {
        assertDoesNotThrow(() -> new Config(validEnv()).validate());
    }

    @Test
    void validateRejectsAMissingSetting() {
        for (String name : validEnv().keySet()) {
            Map<String, String> env = validEnv();
            env.remove(name);
            IllegalStateException error = assertThrows(IllegalStateException.class, () -> new Config(env).validate(), name);
            assertTrue(error.getMessage().startsWith(name), error.getMessage());
        }
    }

    @Test
    void numbersMustBeWholeNumbers() {
        assertRejected("PORT", "abc", Config::getPort);
        assertRejected("PORT", "80.5", Config::getPort);
        assertRejected("MAX_UPLOAD_FILE_SIZE", "500MB", Config::getMaxUploadFileSize);
        assertRejected("TRASH_RETENTION_DAYS", "99999999999999999999", Config::getTrashRetentionDays);
    }

    @Test
    void portMustBeAValidTcpPort() {
        assertRejected("PORT", "0", Config::getPort);
        assertRejected("PORT", "65536", Config::getPort);
        assertEquals(1, configWith("PORT", "1").getPort());
        assertEquals(65535, configWith("PORT", "65535").getPort());
    }

    @Test
    void maxConnectionsMustBePositiveAndBounded() {
        assertRejected("MAX_CONNECTIONS", "0", Config::getMaxConnections);
        assertRejected("MAX_CONNECTIONS", "-5", Config::getMaxConnections);
        assertRejected("MAX_CONNECTIONS", "100001", Config::getMaxConnections);
        assertEquals(100_000, configWith("MAX_CONNECTIONS", "100000").getMaxConnections());
    }

    @Test
    void cookieAgesMustBeBetweenAMinuteAndFourHundredDays() {
        int fourHundredDays = 400 * 24 * 60 * 60;
        for (String name : new String[] { "SESSION_COOKIE_MAX_AGE", "PERSISTENT_COOKIE_MAX_AGE" }) {
            Function<Config, Object> getter = name.startsWith("SESSION") ? Config::getSessionCookieMaxAge : Config::getPersistentCookieMaxAge;
            assertRejected(name, "0", getter);
            assertRejected(name, "59", getter);
            assertRejected(name, String.valueOf(fourHundredDays + 1), getter);
            assertEquals(60, getter.apply(configWith(name, "60")));
            assertEquals(fourHundredDays, getter.apply(configWith(name, String.valueOf(fourHundredDays))));
        }
    }

    @Test
    void maxUploadSizeMustBePositiveAndAtMostOneTebibyte() {
        long oneTebibyte = 1024L * 1024 * 1024 * 1024;
        assertRejected("MAX_UPLOAD_FILE_SIZE", "0", Config::getMaxUploadFileSize);
        assertRejected("MAX_UPLOAD_FILE_SIZE", String.valueOf(oneTebibyte + 1), Config::getMaxUploadFileSize);
        // Past the int range, which was the old limit
        assertEquals(10_737_418_240L, configWith("MAX_UPLOAD_FILE_SIZE", "10737418240").getMaxUploadFileSize());
        assertEquals(oneTebibyte, configWith("MAX_UPLOAD_FILE_SIZE", String.valueOf(oneTebibyte)).getMaxUploadFileSize());
    }

    @Test
    void maxJsonBodySizeMustBeBetweenFourKibibytesAndSixteenMebibytes() {
        assertRejected("MAX_JSON_BODY_SIZE", "0", Config::getMaxJsonBodySize);
        assertRejected("MAX_JSON_BODY_SIZE", "4095", Config::getMaxJsonBodySize);
        assertRejected("MAX_JSON_BODY_SIZE", String.valueOf(16 * 1024 * 1024 + 1), Config::getMaxJsonBodySize);
        assertEquals(4096, configWith("MAX_JSON_BODY_SIZE", "4096").getMaxJsonBodySize());
        assertEquals(65536, configWith("MAX_JSON_BODY_SIZE", "65536").getMaxJsonBodySize());
        assertEquals(16 * 1024 * 1024, configWith("MAX_JSON_BODY_SIZE", String.valueOf(16 * 1024 * 1024)).getMaxJsonBodySize());
    }

    @Test
    void trashRetentionMustBeBetweenOneDayAndTenYears() {
        assertRejected("TRASH_RETENTION_DAYS", "0", Config::getTrashRetentionDays);
        assertRejected("TRASH_RETENTION_DAYS", "-1", Config::getTrashRetentionDays);
        assertRejected("TRASH_RETENTION_DAYS", "3651", Config::getTrashRetentionDays);
        assertEquals(1, configWith("TRASH_RETENTION_DAYS", "1").getTrashRetentionDays());
        assertEquals(3650, configWith("TRASH_RETENTION_DAYS", "3650").getTrashRetentionDays());
    }

    @Test
    void httpsEnabledMustBeTrueOrFalse() {
        assertTrue(configWith("HTTPS_ENABLED", "true").getHttpsEnabled());
        assertTrue(configWith("HTTPS_ENABLED", "TRUE").getHttpsEnabled());
        assertFalse(configWith("HTTPS_ENABLED", "false").getHttpsEnabled());
        assertRejected("HTTPS_ENABLED", "ture", Config::getHttpsEnabled);
        assertRejected("HTTPS_ENABLED", "yes", Config::getHttpsEnabled);
        assertRejected("HTTPS_ENABLED", "1", Config::getHttpsEnabled);
    }

}
