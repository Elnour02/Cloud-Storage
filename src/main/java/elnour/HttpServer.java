package elnour;

import java.util.HashMap;
import java.util.Map;
import java.io.*;
import java.net.*;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HttpServer {

    private Map<String, String> env;
    private int port;
    private Path storagePath;

    public HttpServer() {
        loadEnv();
        port = Integer.parseInt(env.get("PORT"));
        storagePath = Path.of(env.get("STORAGE_PATH"))
            .toAbsolutePath()
            .normalize();
    }

    public void start() {
        int workerCount = Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService requestExecutor = Executors.newFixedThreadPool(workerCount);

        try {
            ServerSocket ss = new ServerSocket(port);

            System.out.println("Server started. Listening on port " + port);

            while (true) {
                Socket s = ss.accept();
                System.out.println();
                System.out.println("Client connected with ip " + s.getInetAddress());

                requestExecutor.submit(() -> handleRequest(s));
            }
        } 
        catch (IOException e) {
            System.out.println("Server Error: " + e);
        }
        finally {
            requestExecutor.shutdown();
        }
    }

    private void loadEnv() {
        try {
            env = new HashMap<>();

            Path envFile = Path.of(".env");

            for (String line : Files.readAllLines(envFile)) {
                line = line.trim();

                if (line.isEmpty() || line.startsWith("#"))
                    continue;

                if (!line.contains("="))
                    continue;

                String[] parts = line.split("=");

                if (parts.length != 2)
                    continue;

                String key = parts[0].trim();
                String value = parts[1].trim();

                env.put(key, value);
            }
        } 
        catch (IOException e) {
            System.out.println("Loading .env File Error" + e);
        }
    }

    private void handleRequest(Socket s) {
        try {
            InputStream is = s.getInputStream();
            OutputStream os = s.getOutputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(is));

            String[] request = new String[50];
            int i = 0;

            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty())
                    break;
                request[i++] = line;
            }

            String firstLine = request[0];

            if (firstLine != null) {
                String[] parts = firstLine.split(" ");

                if (parts.length == 3) {
                    String requestMethod = parts[0];
                    String path = parts[1];

                    for (int j = 0; j < request.length; j++) {
                        if (request[j] != null) 
                            System.out.println(request[j]);
                    }

                    if (requestMethod.equalsIgnoreCase("GET")) {
                        if (path.equals("/")) 
                            sendIndex(os);

                        else if (path.equals("/static/style.css")) 
                            sendStaticFile(os, "static/style.css", "text/css");

                        else if (path.equals("/static/app.js")) 
                            sendStaticFile(os, "static/app.js", "application/javascript");
                        
                        else if (path.equals("/api/files"))
                            sendFiles(os);

                        else
                            sendTextResponse(os, "404 Not Found", "Not Found");
                    }
                    
                }
                else
                    System.out.println("Request Line Error");
            }
            else
                System.out.println("Request Error");
        
            os.close();
            s.close();
        }
        catch(IOException e) {
            System.out.println("Handle Request Error: " + e);
        }
    }

    private void sendIndex(OutputStream os) {
        sendStaticFile(os, "templates/index.html", "text/html");
    }

    private void sendStaticFile(OutputStream os, String resourceName, String contentType) {
        try {
            InputStream resource = HttpServer.class.getClassLoader().getResourceAsStream(resourceName);

            if (resource == null) {
                sendTextResponse(os, "404 Not Found", "Not Found");
                return;
            }

            byte[] data = resource.readAllBytes();

            String response =
                    "HTTP/1.1 200 OK"
                    + "Content-Type: " + contentType + "\n"
                    + "Content-Length: " + data.length + "\n\n";

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.out.println("Static File Error: " + e);
        }
    }

    private void sendFiles(OutputStream os) {
        try {
            StringBuilder json = new StringBuilder("[");
            boolean first = true;

            DirectoryStream<Path> s = Files.newDirectoryStream(storagePath);

            for (Path path : s) {

                if (!first)
                    json.append(",");

                first = false;

                json.append("{");

                json.append("\"name\":\"");
                json.append(
                        path.getFileName()
                                .toString()
                                .replace("\\", "\\\\")
                                .replace("\"", "\\\"")
                );
                json.append("\",");

                json.append("\"directory\":");
                json.append(Files.isDirectory(path));

                json.append("}");
            }

            json.append("]");

            sendTextResponse(os, "200 OK", json.toString(), "application/json");

            s.close();
        } 
        catch (IOException e) {
            System.out.println("List Files Error: " + e);
            sendTextResponse(os, "500 Internal Server Error", "Could not read storage.");
        }
    }

    private void sendTextResponse(OutputStream os, String status, String message) {
        sendTextResponse(os, status, message, "text/plain");
    }

    private void sendTextResponse(OutputStream os, String status, String message, String contentType) {
        try {
            byte[] data = message.getBytes();

            String response =
                    "HTTP/1.1 " + status + "\n"
                    + "Content-Type: " + contentType + "\n"
                    + "Content-Length: " + data.length + "\n\n";

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.out.println("Send Response Error: " + e);
        }
    }

}