package elnour.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import elnour.user.UserRepository;
import elnour.user.User;

public class AuthService {

    public enum AuthResult {
        SUCCESS,
        INVALID_CREDENTIALS,
        INVALID_INPUT,
        USERNAME_ALREADY_EXISTS
    }

    private final UserRepository userRepo;

    public AuthService(UserRepository userRepository) {
        this.userRepo = userRepository;
    }

    public AuthResult authenticateUser(Boolean isRegistration, String username, String password, String confirmPassword) throws SQLException {
        boolean validCredentials = validateCredentials(username, password, confirmPassword, isRegistration);

        if (!validCredentials) 
            return AuthResult.INVALID_INPUT;
        
        if (isRegistration) {
            String passwordHash = hashPassword(password);
            try {
                userRepo.insertUser(username, passwordHash);
                return AuthResult.SUCCESS;
            }
            catch (SQLException e) {
                if ("23505".equals(e.getSQLState()))
                    return AuthResult.USERNAME_ALREADY_EXISTS;
                throw e;
            }
        }
        else {
            User user = userRepo.getUserByUsername(username);
            
            if (user != null && verifyPassword(password, user.getPasswordHash()))
                return AuthResult.SUCCESS;
            else
                return AuthResult.INVALID_CREDENTIALS;
        }
    }

    private boolean validateCredentials(String username, String password, String confirmPassword, boolean isRegistration) {
        return isRegistration
                ? username != null && !username.isEmpty() && username.length() <= 20 && username.matches("[\\p{L}0-9_-]+")
                        && password != null && password.length() >= 8 && password.length() <= 64
                        && confirmPassword != null && confirmPassword.length() >= 8 && confirmPassword.length() <= 64
                        && password.equals(confirmPassword)
                : username != null && !username.isEmpty() && username.length() <= 20 && username.matches("[\\p{L}0-9_-]+")
                        && password != null && password.length() >= 8 && password.length() <= 64;
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);

        byte[] hash = new byte[32];
        try {
            generateArgon2Hash(password, salt, hash);

            Base64.Encoder encoder = Base64.getEncoder().withoutPadding();
            return "argon2id$v=19$m=65536,t=3,p=1$" + encoder.encodeToString(salt) + "$" + encoder.encodeToString(hash);
        }
        finally {
            java.util.Arrays.fill(hash, (byte) 0);
            java.util.Arrays.fill(salt, (byte) 0);
        }
    }

    private boolean verifyPassword(String password, String encodedHash) {
        if (encodedHash == null)
            return false;

        String[] hashParts = encodedHash.split("\\$", -1);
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
            return MessageDigest.isEqual(expectedHash, actualHash);
        }
        finally {
            java.util.Arrays.fill(salt, (byte) 0);
            java.util.Arrays.fill(expectedHash, (byte) 0);
            java.util.Arrays.fill(actualHash, (byte) 0);
        }
    }

    private void generateArgon2Hash(String password, byte[] salt, byte[] hash) {
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        Argon2Parameters parameters = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(3)
                .withMemoryAsKB(65536)
                .withParallelism(1)
                .withSalt(salt)
                .build();

        try {
            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(parameters);
            generator.generateBytes(passwordBytes, hash);
        }
        finally {
            java.util.Arrays.fill(passwordBytes, (byte) 0);
        }
    } 

}
