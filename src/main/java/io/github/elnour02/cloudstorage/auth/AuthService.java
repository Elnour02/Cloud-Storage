package io.github.elnour02.cloudstorage.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.concurrent.Semaphore;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import oshi.SystemInfo;

import io.github.elnour02.cloudstorage.user.UserRepository;
import io.github.elnour02.cloudstorage.user.User;

public class AuthService {

    public enum AuthResult {
        SUCCESS,
        INVALID_CREDENTIALS,
        INVALID_INPUT,
        USERNAME_ALREADY_EXISTS
    }

    // 64 MiB per hash, the OWASP-recommended Argon2id memory cost
    private static final long ARGON2_MEMORY_BYTES = 65536L * 1024;

    private final UserRepository userRepo;
    private final Semaphore hashPermits;
    // Checked instead of a real hash when the username does not exist, so that login takes as long as a wrong password
    // for an existing user. Without it an unknown username returns in milliseconds instead of running Argon2, and the
    // response time would reveal which usernames exist. Made from a random password, so nothing can match it
    private final String dummyPasswordHash;

    public AuthService(UserRepository userRepository) {
        this.userRepo = userRepository;

        // Every hash occupies a core and 64 MiB, so cap concurrent hashes at half the cores and a quarter
        // of the heap; a burst of logins then queues instead of exhausting CPU or memory
        int cpuCores = Math.min(new SystemInfo().getHardware().getProcessor().getPhysicalProcessorCount(), Runtime.getRuntime().availableProcessors());
        int byProcessors = Math.max(1, cpuCores / 2);
        int byMemory = (int) Math.max(1, Runtime.getRuntime().maxMemory() / 4 / ARGON2_MEMORY_BYTES);
        int maxConcurrentHashes = Math.min(byProcessors, byMemory);
        this.hashPermits = new Semaphore(maxConcurrentHashes, true);

        System.out.println("Maximum concurrent password hashes: " + maxConcurrentHashes);

        byte[] randomPassword = new byte[32];
        new SecureRandom().nextBytes(randomPassword);
        this.dummyPasswordHash = hashPassword(Base64.getEncoder().encodeToString(randomPassword));
    }

    public AuthResult login(String username, String password) throws SQLException {
        if (!isValidUsername(username) || !isValidPassword(password))
            return AuthResult.INVALID_INPUT;

        User user = userRepo.getUserByUsername(username);
        if (user == null) {
            verifyPassword(password, dummyPasswordHash);
            return AuthResult.INVALID_CREDENTIALS;
        }

        if (verifyPassword(password, user.getPasswordHash()))
            return AuthResult.SUCCESS;

        return AuthResult.INVALID_CREDENTIALS;
    }

    public AuthResult register(String username, String password, String confirmPassword) throws SQLException {
        if (!isValidUsername(username) || !isValidPassword(password) || !isValidPassword(confirmPassword) || !password.equals(confirmPassword))
            return AuthResult.INVALID_INPUT;

        String passwordHash = hashPassword(password);
        try {
            userRepo.insertUser(username, passwordHash);
            return AuthResult.SUCCESS;
        }
        catch (SQLException e) {
            // 23505 = unique_violation: the username is already taken
            if ("23505".equals(e.getSQLState()))
                return AuthResult.USERNAME_ALREADY_EXISTS;
            throw e;
        }
    }

    private boolean isValidUsername(String username) {
        int length = username == null ? 0 : username.codePointCount(0, username.length());
        return username != null
                && length >= 3
                && length <= 20
                && username.matches("[\\p{L}0-9_-]+");
    }

    private boolean isValidPassword(String password) {
        return password != null && password.codePointCount(0, password.length()) >= 8 && password.codePointCount(0, password.length()) <= 64;
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);

        byte[] hash = new byte[32];
        try {
            generateArgon2Hash(password, salt, hash);

            Base64.Encoder encoder = Base64.getEncoder().withoutPadding();
            // Stored as algorithm$version$parameters$salt$hash, modelled on the PHC string format
            return "argon2id$v=19$m=65536,t=3,p=1$" + encoder.encodeToString(salt) + "$" + encoder.encodeToString(hash);
        }
        finally {
            // Wipe secret material from memory as soon as it is no longer needed
            java.util.Arrays.fill(hash, (byte) 0);
            java.util.Arrays.fill(salt, (byte) 0);
        }
    }

    private boolean verifyPassword(String password, String encodedHash) {
        if (encodedHash == null)
            return false;

        String[] hashParts = encodedHash.split("\\$", -1);
        // Only the exact current parameters are accepted, so a stored hash can never request a different cost
        if (hashParts.length != 5 || !"argon2id".equals(hashParts[0]) || !"v=19".equals(hashParts[1]) || !"m=65536,t=3,p=1".equals(hashParts[2]))
            return false;

        byte[] salt;
        byte[] expectedHash;
        try {
            salt = Base64.getDecoder().decode(hashParts[3]);
            expectedHash = Base64.getDecoder().decode(hashParts[4]);
        }
        catch (IllegalArgumentException e) {
            return false;
        }

        if (salt.length != 16 || expectedHash.length != 32) {
            java.util.Arrays.fill(salt, (byte) 0);
            java.util.Arrays.fill(expectedHash, (byte) 0);
            return false;
        }

        byte[] actualHash = new byte[expectedHash.length];
        try {
            generateArgon2Hash(password, salt, actualHash);
            // Constant-time comparison, so response timing does not reveal how much of the hash matched
            return MessageDigest.isEqual(expectedHash, actualHash);
        }
        finally {
            java.util.Arrays.fill(salt, (byte) 0);
            java.util.Arrays.fill(expectedHash, (byte) 0);
            java.util.Arrays.fill(actualHash, (byte) 0);
        }
    }

    // Package-private so tests can count how often a hash is computed
    void generateArgon2Hash(String password, byte[] salt, byte[] hash) {
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        Argon2Parameters parameters = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(3)
                .withMemoryAsKB((int) (ARGON2_MEMORY_BYTES / 1024))
                .withParallelism(1)
                .withSalt(salt)
                .build();

        hashPermits.acquireUninterruptibly();
        try {
            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(parameters);
            generator.generateBytes(passwordBytes, hash);
        }
        finally {
            hashPermits.release();
            java.util.Arrays.fill(passwordBytes, (byte) 0);
        }
    } 

}
