package elnour;

import elnour.auth.AuthService;
import elnour.auth.PasswordService;
import elnour.config.Config;
import elnour.database.Database;
import elnour.server.ResponseService;
import elnour.server.RequestHandler;
import elnour.server.Server;
import elnour.server.SessionService;
import elnour.user.UserRepository;

public class Main {
    
    public static void main(String[] args) {

        Config config = new Config();

        Database database = new Database(config);

        UserRepository userRepository = new UserRepository(database);

        PasswordService passwordService = new PasswordService();

        AuthService authService = new AuthService(passwordService, userRepository);

        ResponseService responseService = new ResponseService();

        SessionService sessionService = new SessionService();

        RequestHandler requestHandler = new RequestHandler(config, responseService, authService, sessionService);

        Server server = new Server(config, requestHandler);
        
        server.start();
    }

}
