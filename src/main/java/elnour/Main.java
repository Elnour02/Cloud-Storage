package elnour;

import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import elnour.auth.AuthService;
import elnour.auth.PasswordService;
import elnour.config.Config;
import elnour.database.Database;
import elnour.file.FileRepository;
import elnour.file.FileService;
import elnour.server.ResponseService;
import elnour.server.RequestHandler;
import elnour.server.Server;
import elnour.session.SessionRepository;
import elnour.session.SessionService;
import elnour.user.UserRepository;

public class Main {
    
    public static void main(String[] args) {

        Config config = new Config();

        Database database = new Database(config);

        UserRepository userRepository = new UserRepository(database);

        FileRepository fileRepository = new FileRepository(database);
        
        FileService fileService = new FileService(fileRepository, userRepository);

        PasswordService passwordService = new PasswordService();

        AuthService authService = new AuthService(passwordService, userRepository);

        ResponseService responseService = new ResponseService();

        SessionRepository sessionRepository = new SessionRepository(database);

        SessionService sessionService = new SessionService(sessionRepository, userRepository, config);

        RequestHandler requestHandler = new RequestHandler(config, responseService, authService, sessionService, fileService);

        Server server = new Server(config, requestHandler);

        ScheduledExecutorService sessionCleanupExecutor = Executors.newSingleThreadScheduledExecutor();
        sessionCleanupExecutor.scheduleWithFixedDelay(() -> {
            try {
                int deletedSessions = sessionService.deleteExpiredSessions();
                System.out.println("Expired session cleanup complete; deleted " + deletedSessions + " session(s)");
            }
            catch (SQLException e) {
                System.err.println("Expired session cleanup error: " + e);
            }
        }, 0, 1, TimeUnit.DAYS);

        try {
            server.start();
        }
        finally {
            sessionCleanupExecutor.shutdownNow();
            database.close();
        }
    }

}
