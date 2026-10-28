package elnour.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

import elnour.auth.AuthService;
import elnour.config.Config;
import elnour.file.FileService;
import elnour.session.SessionService;

public class RequestHandler {

    private final Config config;
    private final ResponseService responseServ;
    private final AuthService authServ;
    private final SessionService sessionServ;
    private final FileService fileServ;

    public RequestHandler(Config config, ResponseService responseServ, AuthService authServ, SessionService sessionServ, FileService fileServ) {
        this.config = config;
        this.responseServ = responseServ;
        this.authServ = authServ;
        this.sessionServ = sessionServ;
        this.fileServ = fileServ;
    }

    public void handleRequest(Socket socket) {
        try (Socket s = socket;
            InputStream is = s.getInputStream();
            OutputStream os = s.getOutputStream()) {
            ArrayList<String> request = new ArrayList<>();
            
            String line;
            int contentLength = 0;

            while ((line = readHttpLine(is)) != null) {
                if (line.isEmpty())
                    break;
                
                request.add(line);

                if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) 
                    contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
            }

            if (request.isEmpty()) {
                System.err.println("Empty HTTP request");
                return;
            }

            String firstLine = request.get(0);

            if (firstLine == null) {
                System.err.println("Request Error");
                return;
            }

            String[] parts = firstLine.split(" ");

            if (parts.length != 3) {
                System.err.println("Request Line Error");
                return;
            }

            String requestMethod = parts[0];
            String path = parts[1];

            for (String reqLine : request)
                System.out.println(reqLine);
            
            if (requestMethod.equalsIgnoreCase("GET"))
                handleGet(os, path, request);
            else if (requestMethod.equalsIgnoreCase("POST"))
                handlePost(is, os, path, contentLength, request);
        }
        catch (IOException e) {
            System.err.println("Handle Request Error: " + e);
        }
    }

    private String readHttpLine(InputStream is) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();

        int current;
        while ((current = is.read()) != -1) {
            if (current == '\n')
                break;

            if (current != '\r')
                line.write(current);
        }

        if (current == -1 && line.size() == 0)
            return null;

        return line.toString(StandardCharsets.UTF_8);
    }

    private String getCookieValue(ArrayList<String> request) {
        for (String line : request) {
            if (line == null) 
                continue;
            
            if (line.regionMatches(true, 0, "Cookie:", 0, 7)) {

                String cookies = line.substring(7).trim();

                for (String cookie : cookies.split(";")) {
                    String[] parts = cookie.trim().split("=", 2);

                    if (parts.length == 2 && parts[0].trim().equals("SESSION_ID"))
                        return parts[1].trim();
                }
            }
        }

        return null;
    }

    private List<Long> parseFolderIds(String path) {
        String prefix = "/api/files";
        if (path.equals(prefix) || path.equals(prefix + "/"))
            return List.of();
        if (!path.startsWith(prefix + "/"))
            return null;

        String[] encodedIds = path.substring(prefix.length() + 1).split("/", -1);
        List<Long> folderIds = new ArrayList<>(encodedIds.length);
        for (String encodedId : encodedIds) {
            try {
                long folderId = Long.parseLong(encodedId);
                if (folderId <= 0)
                    return null;
                folderIds.add(folderId);
            }
            catch (NumberFormatException e) {
                return null;
            }
        }
        return folderIds;
    }

    private List<Long> parseFolderIds(Object value) {
        if (!(value instanceof List<?> encodedIds))
            return null;

        List<Long> folderIds = new ArrayList<>(encodedIds.size());
        for (Object encodedId : encodedIds) {
            if (!(encodedId instanceof String id))
                return null;
            try {
                long folderId = Long.parseLong(id);
                if (folderId <= 0)
                    return null;
                folderIds.add(folderId);
            }
            catch (NumberFormatException e) {
                return null;
            }
        }
        return folderIds;
    }

    @SuppressWarnings("unchecked")
	private void handleGet(OutputStream os, String path, ArrayList<String> request) {
        String sessionId = getCookieValue(request);
        String username;
        try {
            username = sessionServ.getUsername(sessionId);
        }
        catch (java.sql.SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        if (path.equals("/") && username != null) {
            responseServ.sendRedirect(os, "/files");
        }
        
        else if ((path.equals("/files") || path.startsWith("/files/")) && username == null) {
            responseServ.sendRedirect(os, "/");
        }

        else if (path.equals("/files/")) {
            responseServ.sendRedirect(os, "/files");
        }
        
        else if (path.equals("/") || path.equals("/files") || path.startsWith("/files/")) {
            if (username != null) 
                responseServ.sendFile(os, "templates/files.html", "text/html");
            else
                responseServ.sendFile(os, "templates/login.html", "text/html");
        }

        else if (path.equals("/api/user/me/username")) {
            if (username == null) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            JSONObject user = new JSONObject();
            user.put("username", username);
            responseServ.sendTextResponse(os, "200 OK", user.toJSONString(), "application/json");
        }

        else if (path.equals("/api/files") || path.startsWith("/api/files/")) {
            if (username == null) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            try {
                List<Long> folderPath = parseFolderIds(path);
                if (folderPath == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }
                ArrayList<Map<String, Object>> files = fileServ.getFolderContents(username, folderPath);
                if (files == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }
                responseServ.sendTextResponse(os, "200 OK", JSONValue.toJSONString(files), "application/json");
            }
            catch (java.sql.SQLException e) {
                System.err.println("Load user files error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load files", "text/plain");
            }
        }

        else if (path.equals("/static/login.css"))
            responseServ.sendFile(os, "static/login.css", "text/css");

        else if (path.equals("/static/login.js"))
            responseServ.sendFile(os, "static/login.js", "application/javascript");

        else if (path.equals("/static/files.css"))
            responseServ.sendFile(os, "static/files.css", "text/css");

        else if (path.equals("/static/files.js"))
            responseServ.sendFile(os, "static/files.js", "application/javascript");

        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

    private void handlePost(InputStream is, OutputStream os, String path, int contentLength, ArrayList<String> request) throws IOException {
        byte[] payloadBytes = is.readNBytes(contentLength);

        if (payloadBytes.length != contentLength) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Incomplete request body", "text/plain");
            return;
        }

        String payload = new String(payloadBytes, StandardCharsets.UTF_8);
        Object parsedPayload = JSONValue.parse(payload);

        if (path.equals("/api/files/create")) {
            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
            }
            catch (java.sql.SQLException e) {
                System.err.println("Load session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
                return;
            }

            if (username == null) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            if (!(parsedPayload instanceof JSONObject jsonObject)) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid folder request", "text/plain");
                return;
            }

            List<Long> folderPath = parseFolderIds(jsonObject.get("parentPath"));
            if (folderPath == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                return;
            }

            String folderName = jsonObject.get("name") instanceof String value ? value : null;
            try {
                FileService.FolderCreationResult result = fileServ.createFolder(username, folderPath, folderName);
                switch (result) {
                    case CREATED:
                            responseServ.sendTextResponse(os, "201 Created", "Created", "text/plain");
                            break;

                    case INVALID_NAME:
                            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid folder name", "text/plain");
                            break;
                            
                    case PARENT_NOT_FOUND:
                            responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                            break;

                    case ALREADY_EXISTS:
                            responseServ.sendTextResponse(os, "409 Conflict", "A folder with that name already exists", "text/plain");
                }
            }
            catch (java.sql.SQLException e) {
                System.err.println("Create folder error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to create folder", "text/plain");
            }
        }

        else if (path.equals("/api/auth/login") || path.equals("/api/auth/register")) {
            boolean isRegistration = path.equals("/api/auth/register");

            if (!(parsedPayload instanceof JSONObject jsonObject)) {
                responseServ.sendTextResponse(
                        os,
                        isRegistration ? "400 Bad Request" : "401 Unauthorized",
                        isRegistration ? "Bad Request" : "Username and/or password is incorrect",
                        "text/plain"
                );
                return;
            }

            String username = jsonObject.get("username") instanceof String value ? value : null;
            String password = jsonObject.get("password") instanceof String value ? value : null;
            String confirmPassword = jsonObject.get("confirmPassword") instanceof String value ? value : null;
            boolean rememberMe = Boolean.TRUE.equals(jsonObject.get("rememberMe"));

            AuthService.AuthResult authResult;
            try {
                authResult = authServ.authenticateUser(isRegistration, username, password, confirmPassword);
            }
            catch (java.sql.SQLException e) {
                System.err.println("Authenticate user error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Internal server error", "text/plain");
                return;
            }

            switch (authResult) {
                case SUCCESS:
                    String sessionId;
                    try {
                        sessionId = sessionServ.createSession(username, rememberMe);
                    }
                    catch (java.sql.SQLException e) {
                        System.err.println("Create session error: " + e);
                        responseServ.sendTextResponse(os, "500 Internal Server Error", "Internal server error", "text/plain");
                        break;
                    }

                    String cookie = "SESSION_ID=" + sessionId + "; Path=/" + "; HttpOnly" + "; SameSite=Lax";
                    if (rememberMe)
                        cookie += "; Max-Age=" + config.getPersistentCookieMaxAge();

                    responseServ.sendTextResponseWithCookie(
                            os, 
                            isRegistration ? "201 Created" : "200 OK", 
                            isRegistration ? "Created" : "Received", 
                            cookie, 
                            "text/plain"
                    );
                    break;

                case INVALID_INPUT:
                    responseServ.sendTextResponse(
                            os,
                            isRegistration ? "400 Bad Request" : "401 Unauthorized",
                            isRegistration ? "Bad Request" : "Username and/or password is incorrect",
                            "text/plain"
                    );
                    break;

                case USERNAME_ALREADY_EXISTS:
                    responseServ.sendTextResponse(os, "409 Conflict", "Username already exists", "text/plain");
                    break;

                case INVALID_CREDENTIALS:
                    responseServ.sendTextResponse(os, "401 Unauthorized", "Username and/or password is incorrect", "text/plain");
            }
        }
        
        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

}
