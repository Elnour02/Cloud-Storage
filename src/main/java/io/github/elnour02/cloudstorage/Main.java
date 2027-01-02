package io.github.elnour02.cloudstorage;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import io.github.elnour02.cloudstorage.auth.AuthService;
import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.database.Database;
import io.github.elnour02.cloudstorage.file.FileRepository;
import io.github.elnour02.cloudstorage.file.FileService;
import io.github.elnour02.cloudstorage.server.ResponseService;
import io.github.elnour02.cloudstorage.server.RequestHandler;
import io.github.elnour02.cloudstorage.server.Server;
import io.github.elnour02.cloudstorage.session.SessionRepository;
import io.github.elnour02.cloudstorage.session.SessionService;
import io.github.elnour02.cloudstorage.user.UserRepository;

public class Main {
    
    public static void main(String[] args) {

        Config config = new Config();
        // Stop here on a missing or invalid setting rather than on the first request that reads it
        config.validate();

        Database database = new Database(config);

        UserRepository userRepository = new UserRepository(database);

        FileRepository fileRepository = new FileRepository(database);
        
        FileService fileService = new FileService(fileRepository, userRepository, config);

        AuthService authService = new AuthService(userRepository);

        ResponseService responseService = new ResponseService();

        SessionRepository sessionRepository = new SessionRepository(database);

        SessionService sessionService = new SessionService(sessionRepository, userRepository, config);

        RequestHandler requestHandler = new RequestHandler(config, responseService, authService, sessionService, fileService);

        Server server = new Server(config, requestHandler);

        // Daily housekeeping: each task runs once at startup and then every 24 hours
        ScheduledExecutorService cleanupExecutor = Executors.newScheduledThreadPool(4);

        cleanupExecutor.scheduleWithFixedDelay(() -> {
            try {
                int deletedSessions = sessionService.deleteExpiredSessions();
                System.out.println("Expired session cleanup complete; deleted " + deletedSessions + " session(s)");
            }
            catch (SQLException e) {
                System.err.println("Expired session cleanup error: " + e);
            }
        }, 0, 1, TimeUnit.DAYS);

        cleanupExecutor.scheduleWithFixedDelay(() -> {
            try {
                // The one-day grace period keeps uploads that are still in progress safe
                int deletedFiles = fileService.deleteStaleUploadArtifacts(Instant.now().minus(1, ChronoUnit.DAYS));
                System.out.println("Stale upload artifact cleanup complete; deleted " + deletedFiles + " file(s)");
            }
            catch (SQLException | IOException e) {
                System.err.println("Stale upload artifact cleanup error: " + e);
            }
        }, 0, 1, TimeUnit.DAYS);
        
        cleanupExecutor.scheduleWithFixedDelay(() -> {
            try {
                // Thumbnails are touched whenever they are served, so this removes only ones not viewed for a day
                int deletedFiles = fileService.deleteExpiredThumbnails(Instant.now().minus(1, ChronoUnit.DAYS));
                System.out.println("Expired thumbnail cleanup complete; deleted " + deletedFiles + " file(s)");
            }
            catch (IOException e) {
                System.err.println("Expired thumbnail cleanup error: " + e);
            }
        }, 0, 1, TimeUnit.DAYS);

        cleanupExecutor.scheduleWithFixedDelay(() -> {
            try {
                int purgedItems = fileService.purgeExpiredTrash();
                System.out.println("Expired trash cleanup complete; permanently deleted " + purgedItems + " item(s)");
            }
            catch (SQLException e) {
                System.err.println("Expired trash cleanup error: " + e);
            }
        }, 0, 1, TimeUnit.DAYS);

        Runtime.getRuntime().addShutdownHook(new Thread(server::shutdown, "server-shutdown"));

        try {
            server.start();
        }
        finally {
            cleanupExecutor.close();
            database.close();
        }
    }

}
