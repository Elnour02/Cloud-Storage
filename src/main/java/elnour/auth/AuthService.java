package elnour.auth;

import java.sql.SQLException;

import elnour.user.UserRepository;
import elnour.user.User;

public class AuthService {

    private final PasswordService passwordServ;
    private final UserRepository userRepo;

    public AuthService(PasswordService passwordServ, UserRepository userRepository) {
        this.passwordServ = passwordServ;
        this.userRepo = userRepository;
    }

    public AuthResult authenticateUser(Boolean isRegistration, String username, String password, String confirmPassword) {
        boolean validCredentials = validateCredentials(username, password, confirmPassword, isRegistration);

        if (validCredentials) {
            if (isRegistration) {
                String passwordHash = passwordServ.hashPassword(password);
                try {
                    userRepo.insertUser(username, passwordHash);
                    return AuthResult.SUCCESS;
                }
                catch (SQLException e) {
                    if ("23505".equals(e.getSQLState())) {
                        return AuthResult.USERNAME_ALREADY_EXISTS;
                    }
                    else {
                        System.err.println("Registration Database Error: " + e);
                        return AuthResult.INTERNAL_ERROR;
                    }
                }
            }
            else {
                try {
                    User user = userRepo.getUserByUsername(username);
                    if (user != null && passwordServ.verifyPassword(password, user.getPasswordHash()))
                        return AuthResult.SUCCESS;
                    else
                        return AuthResult.INVALID_CREDENTIALS;
                }
                catch (SQLException e) {
                    System.err.println("Login Database Error: " + e);
                    return AuthResult.INTERNAL_ERROR;
                }
            }
        }
        else
            return AuthResult.INVALID_INPUT;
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

}
