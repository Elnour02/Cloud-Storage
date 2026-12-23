package io.github.elnour02.cloudstorage.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import io.github.elnour02.cloudstorage.config.Config;

public class Server {

    private final Config config;
    private final RequestHandler reqHandler;
    private volatile boolean running;
    private volatile ServerSocket serverSocket;

    public Server(Config config, RequestHandler reqHandler) {
        this.config = config;
        this.reqHandler = reqHandler;
    }

    public void start() {
        int maxConnections = config.getMaxConnections();
        Semaphore connectionPermits = new Semaphore(maxConnections);

        ExecutorService requestExecutor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("request-", 0).factory());

        System.out.println("Available logical processors: " + Runtime.getRuntime().availableProcessors());
        System.out.println("Maximum concurrent connections: " + maxConnections);

        running = true;

        try (ServerSocket ss = new ServerSocket(config.getPort())) {

            serverSocket = ss;

            System.out.println("Server started, listening on port " + config.getPort());

            while (running) {
                Socket s = ss.accept();

                if (connectionPermits.tryAcquire()) {
                    requestExecutor.execute(() -> {
                        try {
                            reqHandler.handleRequest(s);
                        }
                        finally {
                            connectionPermits.release();
                        }
                    });
                }
                else {
                    System.out.println("Request rejected: server is overloaded");

                    try {
                        s.close();
                    }
                    catch (IOException ex) {
                        System.err.println("Closing socket error: " + ex);
                    }
                }
            }
        }
        catch (IOException e) {
            if (running)
                System.err.println("Server error: " + e);
        }
        finally {
            running = false;
            serverSocket = null;

            requestExecutor.close();

            System.out.println("Server stopped");
        }
    }

    public void shutdown() {
        running = false;

        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        }
        catch (IOException e) {
            System.err.println("Server shutdown error: " + e);
        }
    }

}