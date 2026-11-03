package elnour.server;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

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

    private Long parseFolderId(String value) {
        try {
            long folderId = Long.parseLong(value);
            return folderId > 0 ? folderId : null;
        }
        catch (NumberFormatException e) {
            return null;
        }
    }

    private Long parseIdFromPath(String path, String suffix) {
        String prefix = "/api/files/";
        if (!path.startsWith(prefix))
            return null;

        String idPath = path.substring(prefix.length());
        if (suffix == null) {
            int lastSlash = idPath.lastIndexOf('/');
            idPath = idPath.substring(lastSlash + 1);
        }
        else {
            if (!idPath.endsWith(suffix))
                return null;
            idPath = idPath.substring(0, idPath.length() - suffix.length());
        }
        return parseFolderId(idPath);
    }

    private UUID parseUploadBatchId(String value) {
        try {
            return UUID.fromString(value);
        }
        catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    private String getHeaderValue(ArrayList<String> request, String name) {
        String prefix = name + ":";
        for (String line : request) {
            if (line.regionMatches(true, 0, prefix, 0, prefix.length()))
                return line.substring(prefix.length()).trim();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
	private void handleGet(OutputStream os, String path, ArrayList<String> request) {
        boolean validSession;
        try {
            validSession = sessionServ.validateSession(getCookieValue(request));
        }
        catch (java.sql.SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        if (path.equals("/") && validSession) {
            responseServ.sendRedirect(os, "/files");
        }
        
        else if ((path.equals("/files") || path.startsWith("/files/")) && !validSession) {
            responseServ.sendRedirect(os, "/");
        }

        else if (path.equals("/files/")) {
            responseServ.sendRedirect(os, "/files");
        }
        
        else if (path.equals("/") || path.equals("/files") || path.startsWith("/files/")) {
            if (validSession) 
                responseServ.sendFile(os, "templates/files.html", "text/html");
            else
                responseServ.sendFile(os, "templates/login.html", "text/html");
        }

        else if (path.equals("/api/user/me/username")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Get username from session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to get username", "text/plain");
                return;
            }

            JSONObject user = new JSONObject();
            user.put("username", username);
            responseServ.sendTextResponse(os, "200 OK", user.toJSONString(), "application/json");
        }

        else if (path.equals("/api/files") || path.startsWith("/api/files/")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Get username from session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to get username", "text/plain");
                return;
            }

            if (path.endsWith("/download")) {
                Long fileId = parseIdFromPath(path, "/download");
                if (fileId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }
                
                FileService.Download download;
                try {
                    download = fileServ.createDownload(username, fileId);
                }
                catch (java.io.IOException | java.sql.SQLException e) {
                    System.err.println("Create file download error: " + e);
                    responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to download file", "text/plain");
                    return;
                }

                if (download == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }
                
                try (download) {
                    responseServ.sendDownloadResponse(os, download.path(), download.fileName(), download.contentType());
                }
                catch (java.io.IOException e) {
                    System.err.println("Clean up file download error: " + e);
                }
                return;
            }
            
            try {
                Long folderId = path.equals("/api/files") || path.equals("/api/files/") ? fileServ.getRootFolderId(username) : parseIdFromPath(path, null);
                if (folderId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }
                ArrayList<Map<String, Object>> files = fileServ.getFolderContents(username, folderId);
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

        else if (path.equals("/static/files-navigation.js"))
            responseServ.sendFile(os, "static/files-navigation.js", "application/javascript");

        else if (path.equals("/static/files-list.js"))
            responseServ.sendFile(os, "static/files-list.js", "application/javascript");

        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

    private void handlePost(InputStream is, OutputStream os, String path, int contentLength, ArrayList<String> request) throws IOException {
        if (contentLength < 0) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid content length", "text/plain");
            return;
        }

        Object parsedPayload = null;
        JSONObject jsonObject = null;
        if (!path.equals("/api/files/upload")) {
            byte[] payloadBytes = is.readNBytes(contentLength);
            if (payloadBytes.length != contentLength) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Incomplete request body", "text/plain");
                return;
            }

            String payload = new String(payloadBytes, StandardCharsets.UTF_8);
            parsedPayload = JSONValue.parse(payload);

            if (!(parsedPayload instanceof JSONObject)) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid folder request", "text/plain");
                return;
            }

            jsonObject = (JSONObject) parsedPayload;
        }

        boolean validSession;
        try {
            validSession = sessionServ.validateSession(getCookieValue(request));
        }
        catch (java.sql.SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        if (path.equals("/api/files/create")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            if (!jsonObject.containsKey("parentId")) {
                responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                return;
            }

            Object parentIdValue = jsonObject.get("parentId");
            Long folderId = parentIdValue == null ? null : parentIdValue instanceof String value ? parseFolderId(value) : null;
            if (parentIdValue != null && folderId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                return;
            }

            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Get username from session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to get username", "text/plain");
                return;
            }

            String folderName = jsonObject.get("name") instanceof String value ? value : null;
            try {
                if (folderId == null)
                    folderId = fileServ.getRootFolderId(username);
                if (folderId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }

                FileService.FolderCreationResult result = fileServ.createFolder(username, folderId, folderName);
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

        else if (path.equals("/api/files/upload-batch")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
                UUID batchId = fileServ.createUploadBatch(username);
                if (batchId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "User not found", "text/plain");
                    return;
                }
                responseServ.sendTextResponse(os, "201 Created", batchId.toString(), "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Create upload batch error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to start upload", "text/plain");
            }
        }

        else if (path.equals("/api/files/upload-batch/finalize")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            String batchIdValue = jsonObject.get("batchId") instanceof String value ? value : null;
            UUID batchId = parseUploadBatchId(batchIdValue);
            if (batchId == null) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid upload batch", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                if (!fileServ.finalizeUploadBatch(username, batchId)) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Upload batch not found", "text/plain");
                    return;
                }
                responseServ.sendTextResponse(os, "200 OK", "Finalized", "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Finalize upload batch error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to finalize upload", "text/plain");
            }
        }

        else if (path.equals("/api/files/upload")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            if (contentLength > config.getMaxUploadFileSize()) {
                responseServ.sendTextResponse(os, "413 Content Too Large", "File exceeds the configured upload size limit", "text/plain");
                return;
            }

            UUID batchId = parseUploadBatchId(getHeaderValue(request, "X-Upload-Batch-Id"));
            if (batchId == null) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid upload batch", "text/plain");
                return;
            }

            String encodedPath = getHeaderValue(request, "X-Upload-Path");
            String relativePath;
            try {
                relativePath = encodedPath == null ? null : URLDecoder.decode(encodedPath, StandardCharsets.UTF_8);
            }
            catch (IllegalArgumentException e) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid upload path", "text/plain");
                return;
            }

            String parentIdValue = getHeaderValue(request, "X-Upload-Parent-Id");
            Long parentId = parentIdValue == null || parentIdValue.isEmpty() ? null : parseFolderId(parentIdValue);
            if (parentIdValue != null && !parentIdValue.isEmpty() && parentId == null) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Invalid destination folder", "text/plain");
                return;
            }

            String username;
            try {
                username = sessionServ.getUsername(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Get username from session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to get username", "text/plain");
                return;
            }

            String mimeType = getHeaderValue(request, "Content-Type");
            try {
                FileService.UploadResult result = fileServ.uploadFile(username, batchId, parentId, relativePath, is, contentLength, mimeType);
                switch (result) {
                    case UPLOADED:
                        responseServ.sendTextResponse(os, "201 Created", "Uploaded", "text/plain");
                        break;

                    case INVALID_BATCH:
                        responseServ.sendTextResponse(os, "409 Conflict", "Upload batch is not active", "text/plain");
                        break;

                    case INVALID_PATH:
                        responseServ.sendTextResponse(os, "400 Bad Request", "Invalid upload path or file size", "text/plain");
                        break;

                    case PARENT_NOT_FOUND:
                        responseServ.sendTextResponse(os, "404 Not Found", "Destination folder not found", "text/plain");
                        break;

                    case ALREADY_EXISTS:
                        responseServ.sendTextResponse(os, "409 Conflict", "A file or folder with that name already exists", "text/plain");
                        break;
                }
            }
            catch (EOFException e) {
                responseServ.sendTextResponse(os, "400 Bad Request", "Incomplete upload request body", "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Upload file database error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to upload file", "text/plain");
            }
            catch (IOException e) {
                System.err.println("Upload file storage error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to store uploaded file", "text/plain");
            }
        }

        else if (path.equals("/api/auth/login") || path.equals("/api/auth/register")) {
            boolean isRegistration = path.equals("/api/auth/register");

            String username = jsonObject.get("username") instanceof String value ? value : null;
            String password = jsonObject.get("password") instanceof String value ? value : null;
            String confirmPassword = jsonObject.get("confirmPassword") instanceof String value ? value : null;
            boolean rememberMe = Boolean.TRUE.equals(jsonObject.get("rememberMe"));

            AuthService.AuthResult authResult;
            try {
                authResult = isRegistration ? authServ.register(username, password, confirmPassword) : authServ.login(username, password);
            }
            catch (java.sql.SQLException e) {
                System.err.println("Authenticate user error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to authenticate user", "text/plain");
                return;
            }

            switch (authResult) {
                case SUCCESS:
                    String newSessionId;
                    try {
                        newSessionId = sessionServ.createSession(username, rememberMe);
                    }
                    catch (java.sql.SQLException e) {
                        System.err.println("Create session error: " + e);
                        responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to create new session", "text/plain");
                        break;
                    }

                    if (newSessionId == null) {
                        responseServ.sendTextResponse(os, "404 Not Found", "Session not found", "text/plain");
                        break;
                    }

                    String cookie = "SESSION_ID=" + newSessionId + "; Path=/" + "; HttpOnly" + "; SameSite=Lax";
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
