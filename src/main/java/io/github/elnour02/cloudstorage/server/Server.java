package io.github.elnour02.cloudstorage.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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
        int availableProcessors = Runtime.getRuntime().availableProcessors();
        int workerCount = Math.max(config.getMinWorkers(), availableProcessors * config.getWorkersPerProcessor());
        int queueCapacity = config.getQueueCapacity();

        ThreadPoolExecutor requestExecutor = new ThreadPoolExecutor(
                workerCount,
                workerCount,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                new ThreadPoolExecutor.AbortPolicy()
        );

        System.out.println("Available logical processors: " + availableProcessors);
        System.out.println("Request worker threads: " + workerCount);
        System.out.println("Request queue capacity: " + queueCapacity);

        running = true;

        try (ServerSocket ss = new ServerSocket(config.getPort())) {

            serverSocket = ss;

            System.out.println("Server started, listening on port " + config.getPort());

            while (running) {
                Socket s = ss.accept();

                try {
                    requestExecutor.execute(() -> reqHandler.handleRequest(s));
                }
                catch (RejectedExecutionException e) {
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