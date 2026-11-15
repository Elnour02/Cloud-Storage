package elnour.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import elnour.config.Config;

public class Server {

    private final Config config;
    private final RequestHandler reqHandler;

    public Server(Config config, RequestHandler reqHandler) {
        this.config = config;
        this.reqHandler = reqHandler;
    }

    public void start() {
        int workerCount = Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService requestExecutor = Executors.newFixedThreadPool(workerCount);

        System.out.println("Available processors: " + workerCount);

        try (ServerSocket ss = new ServerSocket(config.getPort())) {

            System.out.println("Server started, listening on port " + config.getPort());

            while (true) {
                Socket s = ss.accept();
                requestExecutor.submit(() -> reqHandler.handleRequest(s));
            }
        }
        catch (IOException e) {
            System.err.println("Server startup error: " + e);
        }
        finally {
            requestExecutor.shutdown();

            try {
                if (!requestExecutor.awaitTermination(10, TimeUnit.SECONDS))
                    requestExecutor.shutdownNow();
            }
            catch (InterruptedException e) {
                requestExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

}