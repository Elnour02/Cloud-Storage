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
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

public class Server {

    private Map<String, String> env;
    private int port;
    private Path storagePath;

    public Server() {
        loadEnv();
        port = Integer.parseInt(env.get("PORT"));
        storagePath = Path.of(env.get("STORAGE_PATH")).toAbsolutePath().normalize();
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
            int contentLength = 0;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty())
                    break;

                request[i++] = line;

                if (line.toLowerCase().startsWith("content-length:")) {
                    contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
                }
            }

            String firstLine = request[0];

            if (firstLine == null) {
                System.out.println("Request Error");
                return;
            }

            String[] parts = firstLine.split(" ");

            if (parts.length != 3) {
                System.out.println("Request Line Error");
                return;
            }

            String requestMethod = parts[0];
            String path = parts[1];

            for (int j = 0; j < request.length; j++) {
                if (request[j] != null) 
                    System.out.println(request[j]);
            }

            if (requestMethod.equalsIgnoreCase("GET")) {
                if (path.equals("/")) 
                    sendFile(os, "templates/login.html", "text/html");

                else if (path.equals("/static/login.css")) 
                    sendFile(os, "static/login.css", "text/css");

                else if (path.equals("/static/login.js")) 
                    sendFile(os, "static/login.js", "application/javascript");

                else
                    sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
            }

            else if (requestMethod.equalsIgnoreCase("POST")) {
                char[] bodyChars = new char[contentLength];
                br.read(bodyChars);

                String body = new String(bodyChars);

                JSONObject jsonObject = (JSONObject) JSONValue.parse(body);

                if (path.equals("/login")) {
                    String username = (String) jsonObject.get("username");
                    String password = (String) jsonObject.get("password");

                    System.out.println("Username: " + username);
                    System.out.println("Password: " + password);

                    sendTextResponse(os, "200 OK", "Received", "text/plain");
                }

                else if (path.equals("/register")) {
                    String username = (String) jsonObject.get("username");
                    String password = (String) jsonObject.get("password");
                    String confirmPassword = (String) jsonObject.get("confirmPassword");

                    System.out.println("Username: " + username);
                    System.out.println("Password: " + password);
                    System.out.println("Confirm Password: " + confirmPassword);

                    sendTextResponse(os, "200 OK", "Received", "text/plain");
                }

                else
                    sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
            }
        
            os.close();
            s.close();
        }
        catch(IOException e) {
            System.out.println("Handle Request Error: " + e);
        }
    }

    private void sendFile(OutputStream os, String resourceName, String contentType) {
        try {
            InputStream resource = Server.class.getClassLoader().getResourceAsStream(resourceName);

            if (resource == null) {
                sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
                return;
            }

            byte[] data = resource.readAllBytes();

            String response =
                    "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Length: " + data.length + "\r\n\r\n";

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.out.println("Static File Error: " + e);
        }
    }

    private void sendTextResponse(OutputStream os, String status, String message, String contentType) {
        try {
            byte[] data = message.getBytes();

            String response =
                    "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Length: " + data.length + "\r\n\r\n";

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.out.println("Send Response Error: " + e);
        }
    }

}