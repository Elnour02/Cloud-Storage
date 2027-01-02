package io.github.elnour02.cloudstorage.server;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;

import com.github.cliftonlabs.json_simple.JsonException;
import com.github.cliftonlabs.json_simple.JsonObject;
import com.github.cliftonlabs.json_simple.Jsoner;

import io.github.elnour02.cloudstorage.auth.AuthService;
import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.file.FileService;
import io.github.elnour02.cloudstorage.session.SessionService;

public class RequestHandler {

    private interface ThumbnailSource {
        FileService.Thumbnail create() throws IOException, SQLException;
    }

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
            // Minimal HTTP/1.1 parsing: one request per connection (every response sends Connection: close).
            // Header lines are read up to the blank line, leaving the stream positioned at the start of the body
            ArrayList<String> request = new ArrayList<>();
            
            String line;
            long contentLength = 0;

            // No size limits here: nginx rejects request lines and headers over its large_client_header_buffers
            // (by default 8 KiB a line, 32 KiB in all) before they reach the app
            while ((line = readHttpLine(is)) != null) {
                if (line.isEmpty())
                    break;
                
                request.add(line);

                if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) 
                    contentLength = Long.parseLong(line.substring("content-length:".length()).trim());
            }

            if (request.isEmpty()) {
                System.err.println("Empty HTTP request");
                return;
            }

            String firstLine = request.get(0);

            if (firstLine == null) {
                System.err.println("Request error");
                return;
            }

            String[] parts = firstLine.split(" ");

            if (parts.length != 3) {
                System.err.println("Request line error");
                return;
            }

            String requestMethod = parts[0];
            String path = parts[1];

            System.out.println("Client connected with ip " + s.getInetAddress().getHostAddress() + " | " + String.join(" | ", request));
            
            if (requestMethod.equalsIgnoreCase("GET"))
                handleGet(os, path, request);

            else if (requestMethod.equalsIgnoreCase("POST"))
                handlePost(is, os, path, contentLength, request);

            else if (requestMethod.equalsIgnoreCase("PATCH"))
                handlePatch(is, os, path, contentLength, request);

            else if (requestMethod.equalsIgnoreCase("DELETE"))
                handleDelete(os, path, request);
            
            else
                responseServ.sendTextResponse(os, "405 Method Not Allowed", "Method Not Allowed", "text/plain");
        }
        catch (IOException e) {
            System.err.println("Handle request error: " + e);
        }
    }

	void handleGet(OutputStream os, String path, ArrayList<String> request) {
        boolean validSession;
        try {
            validSession = sessionServ.validateSession(getCookieValue(request));
        }
        catch (java.sql.SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        // Order matters: sign-in redirects are checked before any page is served
        if (path.equals("/") && validSession) {
            responseServ.sendRedirect(os, "/files");
        }
        
        else if (isFilesPagePath(path) && !validSession) {
            responseServ.sendRedirect(os, "/");
        }

        else if (path.equals("/files/") || path.equals("/trash/") || path.equals("/shared/")) {
            responseServ.sendRedirect(os, path.substring(0, path.length() - 1));
        }

        else if ((path.equals("/preview") || path.startsWith("/preview/")) && !validSession) {
            responseServ.sendRedirect(os, "/");
        }
        
        else if (path.equals("/") || isFilesPagePath(path)) {
            if (validSession) 
                responseServ.sendFile(os, "templates/files.html", "text/html");
            else
                responseServ.sendFile(os, "templates/login.html", "text/html");
        }

        else if (path.equals("/preview") || path.startsWith("/preview/")) {
            responseServ.sendFile(os, "templates/preview.html", "text/html");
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

            JsonObject user = new JsonObject();
            user.put("username", username);
            responseServ.sendTextResponse(os, "200 OK", Jsoner.serialize(user), "application/json");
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

            if (path.endsWith("/thumbnail")) {
                Long fileId = parseIdFromPath(path, "/thumbnail");
                if (fileId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }

                sendThumbnail(os, () -> fileServ.createThumbnail(username, fileId));
                return;
            }

            if (path.endsWith("/view")) {
                Long fileId = parseIdFromPath(path, "/view");
                if (fileId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }

                FileService.Download preview;
                try {
                    preview = fileServ.createPreview(username, fileId);
                }
                catch (java.io.IOException | java.sql.SQLException e) {
                    System.err.println("Create file preview error: " + e);
                    responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to view file", "text/plain");
                    return;
                }

                if (preview == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }

                try (preview) {
                    responseServ.sendInlineResponse(os, preview.path(), preview.fileName(), preview.contentType());
                }
                catch (java.io.IOException e) {
                    System.err.println("Clean up file preview error: " + e);
                }
                return;
            }

            if (path.endsWith("/download")) {
                Long fileId = parseIdFromPath(path, "/download");
                if (fileId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
                    return;
                }
                
                FileService.DownloadSource download;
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

                if (download instanceof FileService.FolderDownload folder) {
                    responseServ.sendStreamingDownloadResponse(os, folder.fileName(), "application/zip", out -> fileServ.writeArchive(folder, out));
                    return;
                }

                FileService.Download file = (FileService.Download) download;
                try (file) {
                    responseServ.sendDownloadResponse(os, file.path(), file.fileName(), file.contentType());
                }
                catch (java.io.IOException e) {
                    System.err.println("Clean up file download error: " + e);
                }
                return;
            }

            if (path.endsWith("/parent")) {
                Long folderId = parseIdFromPath(path, "/parent");
                if (folderId == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }

                ArrayList<Map<String, Object>> parentPath;
                try {
                    parentPath = fileServ.getParentFolderPath(username, folderId);
                }
                catch (SQLException e) {
                    System.err.println("Load parent folder error: " + e);
                    responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load parent folder", "text/plain");
                    return;
                }

                if (parentPath == null) {
                    responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                    return;
                }

                responseServ.sendTextResponse(os, "200 OK", Jsoner.serialize(parentPath), "application/json");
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
                responseServ.sendTextResponse(os, "200 OK", Jsoner.serialize(files), "application/json");
            }
            catch (java.sql.SQLException e) {
                System.err.println("Load user files error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load files", "text/plain");
            }
        }

        else if (path.startsWith("/api/trash/") && path.endsWith("/thumbnail")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long fileId = parseIdFromPath(path, "/api/trash/", "/thumbnail");
            if (fileId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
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

            sendThumbnail(os, () -> fileServ.createTrashThumbnail(username, fileId));
        }

        else if (path.equals("/api/trash")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                // The retention comes with the items so the page can say how long deleted items are kept
                JsonObject trash = new JsonObject();
                trash.put("retentionDays", fileServ.getTrashRetentionDays());
                trash.put("items", fileServ.getTrash(username));
                responseServ.sendTextResponse(os, "200 OK", Jsoner.serialize(trash), "application/json");
            }
            catch (SQLException e) {
                System.err.println("Load trash error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load trash", "text/plain");
            }
        }

        // Static files come from an explicit allowlist rather than mapping the path to the classpath,
        // so path traversal is impossible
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

        else if (path.equals("/static/preview.css"))
            responseServ.sendFile(os, "static/preview.css", "text/css");

        else if (path.equals("/static/preview.js"))
            responseServ.sendFile(os, "static/preview.js", "application/javascript");

        else if (path.equals("/static/vendor/pdfjs/pdf.mjs"))
            responseServ.sendFile(os, "static/vendor/pdfjs/pdf.mjs", "application/javascript");

        else if (path.equals("/static/vendor/pdfjs/pdf.worker.mjs"))
            responseServ.sendFile(os, "static/vendor/pdfjs/pdf.worker.mjs", "application/javascript");

        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

    void handlePost(InputStream is, OutputStream os, String path, long contentLength, ArrayList<String> request) throws IOException {
        if (contentLength < 0) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid content length", "text/plain");
            return;
        }

        if (path.equals("/api/user/me/logout")) {
            boolean validSession;
            try {
                validSession = sessionServ.validateSession(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Load session error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
                return;
            }

            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            try {
                sessionServ.logout(getCookieValue(request));
            }
            catch (SQLException e) {
                System.err.println("Logout user error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to log out", "text/plain");
                return;
            }

            // Same attributes as when the cookie was set, so the browser replaces and expires it
            String logoutCookie = "SESSION_ID=; Path=/; HttpOnly";
            if (config.getHttpsEnabled())
                logoutCookie += "; Secure";
            logoutCookie += "; SameSite=Lax; Max-Age=0";
            responseServ.sendRedirectWithCookie(os, "/", logoutCookie);
            return;
        }

        JsonObject jsonObject = null;
        // Uploads stream their body to disk; every other POST carries a JSON body that is read here in full
        if (!path.equals("/api/files/upload") && !path.endsWith("/upload")) {
            jsonObject = readJsonBody(is, os, contentLength);
            if (jsonObject == null)
                return;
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

        if (path.equals("/api/files/create") || path.endsWith("/create")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long folderId = path.equals("/api/files/create") ? null : parseIdFromPath(path, "/create");
            if (!path.equals("/api/files/create") && folderId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
        
                String folderName = jsonObject.get("name") instanceof String value ? value : null;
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

        else if (path.equals("/api/files/upload") || path.endsWith("/upload")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long parentId = path.equals("/api/files/upload") ? null : parseIdFromPath(path, "/upload");
            if (!path.equals("/api/files/upload") && parentId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "Folder not found", "text/plain");
                return;
            }

            if (contentLength > config.getMaxUploadFileSize()) {
                responseServ.sendTextResponse(os, "413 Content Too Large", "File exceeds the configured upload size limit", "text/plain");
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

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                
                String mimeType = getHeaderValue(request, "Content-Type");
                Instant modifiedAt = parseUploadModifiedAt(getHeaderValue(request, "X-Upload-Modified"));
                FileService.UploadResult result = fileServ.uploadFile(username, parentId, relativePath, is, contentLength, mimeType, modifiedAt);
                switch (result) {
                    case UPLOADED:
                        responseServ.sendTextResponse(os, "201 Created", "Uploaded", "text/plain");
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
                System.err.println("Request body error: " + e);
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

        else if (path.startsWith("/api/trash/") && path.endsWith("/restore")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long fileId = parseIdFromPath(path, "/api/trash/", "/restore");
            if (fileId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "Item not found in trash", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                switch (fileServ.restoreItem(username, fileId)) {
                    case RESTORED:
                        responseServ.sendTextResponse(os, "200 OK", "Restored", "text/plain");
                        break;

                    case NOT_FOUND:
                        responseServ.sendTextResponse(os, "404 Not Found", "Item not found in trash", "text/plain");
                        break;

                    case ALREADY_EXISTS:
                        responseServ.sendTextResponse(os, "409 Conflict", "A file or folder with that name already exists", "text/plain");
                        break;
                }
            }
            catch (SQLException e) {
                System.err.println("Restore from trash error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to restore item", "text/plain");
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
                        responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to create session", "text/plain");
                        break;
                    }

                    String cookie = "SESSION_ID=" + newSessionId + "; Path=/" + "; HttpOnly";
                    if (config.getHttpsEnabled())
                        cookie += "; Secure";
                    cookie += "; SameSite=Lax";
                    // Without Max-Age it is a browser-session cookie that is cleared when the browser closes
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

                // A login gives the same answer for malformed and wrong credentials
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

    void handlePatch(InputStream is, OutputStream os, String path, long contentLength, ArrayList<String> request) throws IOException {
        if (contentLength < 0) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid content length", "text/plain");
            return;
        }

        JsonObject jsonObject = readJsonBody(is, os, contentLength);
        if (jsonObject == null)
            return;

        boolean validSession;
        try {
            validSession = sessionServ.validateSession(getCookieValue(request));
        }
        catch (SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        if (path.startsWith("/api/files/")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long fileId = parseIdFromPath(path, null);
            if (fileId == null) {
                responseServ.sendTextResponse(os, "404 Not Found", "File or folder not found", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                String name = jsonObject.get("name") instanceof String value ? value : null;
                FileService.RenameResult result = fileServ.renameItem(username, fileId, name);
                switch (result) {
                    case RENAMED:
                        responseServ.sendTextResponse(os, "200 OK", "Renamed", "text/plain");
                        break;

                    case INVALID_NAME:
                        responseServ.sendTextResponse(os, "400 Bad Request", "Invalid file or folder name", "text/plain");
                        break;

                    case FILE_NOT_FOUND:
                        responseServ.sendTextResponse(os, "404 Not Found", "File or folder not found", "text/plain");
                        break;

                    case ALREADY_EXISTS:
                        responseServ.sendTextResponse(os, "409 Conflict", "A file or folder with that name already exists", "text/plain");
                        break;
                }
            }
            catch (SQLException e) {
                System.err.println("Rename file or folder error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to rename file or folder", "text/plain");
            }
        }

        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

    void handleDelete(OutputStream os, String path, ArrayList<String> request) {
        boolean validSession;
        try {
            validSession = sessionServ.validateSession(getCookieValue(request));
        }
        catch (SQLException e) {
            System.err.println("Load session error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to load session", "text/plain");
            return;
        }

        if (path.startsWith("/api/files/")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long fileId = parseIdFromPath(path, null);
            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                if (fileId != null && fileServ.trashItem(username, fileId))
                    responseServ.sendTextResponse(os, "200 OK", "Moved to trash", "text/plain");
                else
                    responseServ.sendTextResponse(os, "404 Not Found", "File or folder not found", "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Move to trash error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to move to trash", "text/plain");
            }
        }

        else if (path.equals("/api/trash")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                fileServ.emptyTrash(username);
                responseServ.sendTextResponse(os, "200 OK", "Trash emptied", "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Empty trash error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to empty trash", "text/plain");
            }
        }

        else if (path.startsWith("/api/trash/")) {
            if (!validSession) {
                responseServ.sendTextResponse(os, "401 Unauthorized", "Unauthorized", "text/plain");
                return;
            }

            Long fileId = parseIdFromPath(path, "/api/trash/", null);
            try {
                String username = sessionServ.getUsername(getCookieValue(request));
                if (fileId != null && fileServ.deleteFromTrash(username, fileId))
                    responseServ.sendTextResponse(os, "200 OK", "Deleted permanently", "text/plain");
                else
                    responseServ.sendTextResponse(os, "404 Not Found", "Item not found in trash", "text/plain");
            }
            catch (SQLException e) {
                System.err.println("Delete from trash error: " + e);
                responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to delete item", "text/plain");
            }
        }

        else
            responseServ.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
    }

    // Reads byte by byte because a buffered reader would consume part of the request body.
    // CR is dropped, so both CRLF and bare LF line endings work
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
        return parseIdFromPath(path, "/api/files/", suffix);
    }

    private Long parseIdFromPath(String path, String prefix, String suffix) {
        if (!path.startsWith(prefix))
            return null;

        String idPath = path.substring(prefix.length());
        if (suffix == null) {
            if (idPath.isEmpty() || idPath.indexOf('/') >= 0)
                return null;
        }
        else {
            if (!idPath.endsWith(suffix))
                return null;
            idPath = idPath.substring(0, idPath.length() - suffix.length());
        }
        return parseFolderId(idPath);
    }

    private String getHeaderValue(ArrayList<String> request, String name) {
        String prefix = name + ":";
        for (String line : request) {
            if (line.regionMatches(true, 0, prefix, 0, prefix.length()))
                return line.substring(prefix.length()).trim();
        }
        return null;
    }

    // Client-sent modification time in epoch milliseconds. Returns null (use server time) when the
    // header is missing, invalid or in the future
    private Instant parseUploadModifiedAt(String value) {
        if (value == null || value.isBlank())
            return null;
        try {
            long epochMillis = Long.parseLong(value.trim());
            if (epochMillis <= 0)
                return null;
            Instant modifiedAt = Instant.ofEpochMilli(epochMillis);
            return modifiedAt.isAfter(Instant.now()) ? null : modifiedAt;
        }
        catch (NumberFormatException | java.time.DateTimeException e) {
            return null;
        }
    }

    // Paths that show the files page: folders under /files, plus the trash and the "Shared with you" section.
    // The page reads the path to decide which section to show
    private boolean isFilesPagePath(String path) {
        return path.equals("/files") || path.startsWith("/files/") || path.equals("/trash") || path.equals("/trash/")
                || path.equals("/shared") || path.equals("/shared/");
    }

    // Reads the whole body as a JSON object. On failure it sends a 400 or 413 response and returns null
    private JsonObject readJsonBody(InputStream is, OutputStream os, long contentLength) throws IOException {
        // Checked before anything is read, so an oversized body never reaches memory
        if (contentLength > config.getMaxJsonBodySize()) {
            responseServ.sendTextResponse(os, "413 Content Too Large", "Request body too large", "text/plain");
            return null;
        }

        byte[] payloadBytes = is.readNBytes((int) contentLength);
        if (payloadBytes.length != contentLength) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Incomplete request body", "text/plain");
            return null;
        }

        String payload = new String(payloadBytes, StandardCharsets.UTF_8);
        Object parsedPayload;
        try {
            parsedPayload = Jsoner.deserialize(payload);
        }
        catch (JsonException e) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid folder request", "text/plain");
            return null;
        }

        if (!(parsedPayload instanceof JsonObject parsedObject)) {
            responseServ.sendTextResponse(os, "400 Bad Request", "Invalid folder request", "text/plain");
            return null;
        }
        return parsedObject;
    }

    private void sendThumbnail(OutputStream os, ThumbnailSource source) {
        FileService.Thumbnail thumbnail;
        try {
            thumbnail = source.create();
        }
        catch (IOException | SQLException e) {
            System.err.println("Create thumbnail error: " + e);
            responseServ.sendTextResponse(os, "500 Internal Server Error", "Unable to create thumbnail", "text/plain");
            return;
        }

        if (thumbnail == null) {
            responseServ.sendTextResponse(os, "404 Not Found", "File not found", "text/plain");
            return;
        }

        try (thumbnail) {
            responseServ.sendInlineResponse(os, thumbnail.path(), "thumbnail.jpg", "image/jpeg");
        }
        catch (IOException e) {
            System.err.println("Clean up thumbnail error: " + e);
        }
    }

}
