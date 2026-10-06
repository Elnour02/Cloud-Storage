package elnour;

import java.util.HashMap;
import java.util.Map;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

public class Server {

    private Map<String, String> env;
    private Connection dbConnection;
    private int port;
    private Path storagePath;

    public Server() {
        loadEnv();
        port = Integer.parseInt(env.get("PORT"));
        storagePath = Path.of(env.get("STORAGE_PATH")).toAbsolutePath().normalize();
    }

    public void start() {
        ExecutorService requestExecutor = null;
        ServerSocket ss = null;
        try {
            dbConnection = DriverManager.getConnection(env.get("DB_URL"), env.get("DB_USER"), env.get("DB_PASSWORD"));

            System.out.println("Connected to PostgreSQL.");

            int workerCount = Math.max(2, Runtime.getRuntime().availableProcessors());
            requestExecutor = Executors.newFixedThreadPool(workerCount);

            ss = new ServerSocket(port);

            System.out.println("Server started. Listening on port " + port);

            while (true) {
                Socket s = ss.accept();
                System.out.println();
                System.out.println("Client connected with ip " + s.getInetAddress());

                requestExecutor.submit(() -> handleRequest(s));
            }
        } 
        catch (SQLException | IOException e) {
            System.out.println("Server Startup Error: " + e);
        }
        finally {
            if (ss != null) {
                try {
                    ss.close();
                }
                catch (IOException e) {
                    System.out.println("Server Socket Close Error: " + e);
                }
            }
            if (requestExecutor != null) {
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
            if (dbConnection != null) {
                try {
                    dbConnection.close();
                } catch (SQLException e) {
                    System.out.println("Database Connection Close Error: " + e);
                }
            }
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
            System.out.println("Loading .env File Error: " + e);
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

                Object parsedBody = JSONValue.parse(body);

                if (path.equals("/login") || path.equals("/register")) {
                    boolean isRegistration = path.equals("/register");
                    if (!(parsedBody instanceof JSONObject jsonObject)) {
                        sendTextResponse(
                                os,
                                isRegistration ? "400 Bad Request" : "401 Unauthorized",
                                isRegistration ? "Bad Request" : "Username and/or password is incorrect",
                                "text/plain"
                        );
                    }
                    else {
                        String username = jsonObject.get("username") instanceof String value ? value : null;
                        String password = jsonObject.get("password") instanceof String value ? value : null;
                        String confirmPassword = jsonObject.get("confirmPassword") instanceof String value ? value : null;

                        boolean validCredentials = validateCredentials(username, password, confirmPassword, isRegistration);

                        if (validCredentials) {
                            if (isRegistration) {
                                String passwordHash = hashPassword(password);
                                try {
                                    insertUser(username, passwordHash);
                                    sendTextResponse(os, "201 Created", "Created", "text/plain");
                                }
                                catch (SQLException e) {
                                    if ("23505".equals(e.getSQLState())) {
                                        sendTextResponse(os, "400 Bad Request", "Username already exists", "text/plain");
                                    }
                                    else {
                                        System.err.println("User Registration Database Error: " + e);
                                        sendTextResponse(os, "500 Internal Server Error", "Registration failed", "text/plain");
                                    }
                                }
                            }
                            else {
                                try {
                                    if (verifyUserPassword(username, password))
                                        sendTextResponse(os, "200 OK", "Received", "text/plain");
                                    else {
                                        sendTextResponse(
                                                os,
                                                "401 Unauthorized",
                                                "Username and/or password is incorrect",
                                                "text/plain"
                                        );
                                    }
                                }
                                catch (SQLException e) {
                                    System.err.println("User Login Database Error: " + e);
                                    sendTextResponse(os, "500 Internal Server Error", "Login failed", "text/plain");
                                }
                            }
                        }
                        else {
                            sendTextResponse(
                                    os,
                                    isRegistration ? "400 Bad Request" : "401 Unauthorized",
                                    isRegistration ? "Bad Request" : "Username and/or password is incorrect",
                                    "text/plain"
                            );
                        }
                    }
                }

                else
                    sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
            }
        
            br.close();
            os.close();
            s.close();
        }
        catch(IOException e) {
            System.out.println("Handle Request Error: " + e);
        }
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);

        byte[] hash = new byte[32];
        try {
            generateArgon2Hash(password, salt, hash);

            Base64.Encoder encoder = Base64.getEncoder().withoutPadding();
            return "argon2id$v=19$m=65536,t=3,p=1$"
                    + encoder.encodeToString(salt)
                    + "$"
                    + encoder.encodeToString(hash);
        }
        finally {
            java.util.Arrays.fill(hash, (byte) 0);
            java.util.Arrays.fill(salt, (byte) 0);
        }
    }

    private void generateArgon2Hash(String password, byte[] salt, byte[] hash) {
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        Argon2Parameters parameters = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(3)
                .withMemoryAsKB(65536)
                .withParallelism(1)
                .withSalt(salt)
                .build();

        try {
            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(parameters);
            generator.generateBytes(passwordBytes, hash);
        }
        finally {
            java.util.Arrays.fill(passwordBytes, (byte) 0);
        }
    }

    private boolean verifyUserPassword(String username, String password) throws SQLException {
        String sql = "SELECT password_hash FROM users WHERE username = ?";
        try (PreparedStatement statement = dbConnection.prepareStatement(sql)) {
            statement.setString(1, username);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && verifyPassword(password, result.getString("password_hash"));
            }
        }
    }

    private boolean verifyPassword(String password, String encodedHash) {
        if (encodedHash == null)
            return false;

        String[] hashParts = encodedHash.split("\\$", -1);
        if (hashParts.length != 5
                || !"argon2id".equals(hashParts[0])
                || !"v=19".equals(hashParts[1])
                || !"m=65536,t=3,p=1".equals(hashParts[2])) {
            return false;
        }

        byte[] salt;
        byte[] expectedHash;
        try {
            salt = Base64.getDecoder().decode(hashParts[3]);
            expectedHash = Base64.getDecoder().decode(hashParts[4]);
        }
        catch (IllegalArgumentException e) {
            return false;
        }

        if (salt.length != 16 || expectedHash.length != 32) {
            java.util.Arrays.fill(salt, (byte) 0);
            java.util.Arrays.fill(expectedHash, (byte) 0);
            return false;
        }

        byte[] actualHash = new byte[expectedHash.length];
        try {
            generateArgon2Hash(password, salt, actualHash);
            return MessageDigest.isEqual(expectedHash, actualHash);
        }
        finally {
            java.util.Arrays.fill(salt, (byte) 0);
            java.util.Arrays.fill(expectedHash, (byte) 0);
            java.util.Arrays.fill(actualHash, (byte) 0);
        }
    }

    private void insertUser(String username, String passwordHash) throws SQLException {
        String sql = "INSERT INTO users (username, password_hash) VALUES (?, ?)";
        try (PreparedStatement statement = dbConnection.prepareStatement(sql)) {
            statement.setString(1, username);
            statement.setString(2, passwordHash);
            statement.executeUpdate();
        }
    }

    private boolean validateCredentials(String username, String password, String confirmPassword, boolean isRegistration) {
        return isRegistration
                ? username != null && !username.isEmpty() && username.length() <= 20 && username.matches("[a-zA-Z0-9_-]+")
                        && password != null && password.length() >= 15 && password.length() <= 64
                        && confirmPassword != null && confirmPassword.length() >= 15 && confirmPassword.length() <= 64
                        && password.equals(confirmPassword)
                : username != null && !username.isEmpty() && username.length() <= 20 && username.matches("[a-zA-Z0-9_-]+")
                        && password != null && password.length() >= 15 && password.length() <= 64;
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