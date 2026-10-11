package elnour;

import elnour.auth.AuthService;
import elnour.auth.PasswordService;
import elnour.config.Config;
import elnour.database.Database;
import elnour.server.HttpResponse;
import elnour.server.RequestHandler;
import elnour.server.Server;
import elnour.user.UserRepository;

public class Main {
    
    public static void main(String[] args) {

        Config config = new Config();

        Database database = new Database(config);

        UserRepository userRepository = new UserRepository(database);

        PasswordService passwordService = new PasswordService();

        AuthService authService = new AuthService(passwordService, userRepository);

        HttpResponse httpResponse = new HttpResponse();

        RequestHandler requestHandler = new RequestHandler(httpResponse, authService);

        Server server = new Server(config, requestHandler);
        
        server.start();
    }

}
