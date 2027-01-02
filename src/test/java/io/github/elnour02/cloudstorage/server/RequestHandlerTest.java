package io.github.elnour02.cloudstorage.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;

import com.github.cliftonlabs.json_simple.JsonArray;
import com.github.cliftonlabs.json_simple.JsonObject;
import com.github.cliftonlabs.json_simple.Jsoner;
import org.junit.jupiter.api.Test;

import io.github.elnour02.cloudstorage.auth.AuthService;
import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.file.FileService;
import io.github.elnour02.cloudstorage.session.SessionService;

class RequestHandlerTest {

    private Config config;
    private ResponseService response;
    private AuthService auth;
    private SessionService session;
    private FileService files;
    private RequestHandler handler;

    private static final int MAX_JSON_BODY_SIZE = 64 * 1024;

    @BeforeEach
    void setUp() {
        config = mock(Config.class);
        response = mock(ResponseService.class);
        auth = mock(AuthService.class);
        session = mock(SessionService.class);
        files = mock(FileService.class);
        when(config.getHttpsEnabled()).thenReturn(true);
        when(config.getMaxJsonBodySize()).thenReturn(MAX_JSON_BODY_SIZE);
        handler = new RequestHandler(config, response, auth, session, files);
    }

    @Test
    void getRootRedirectsAuthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/", new ArrayList<>());

        verify(response).sendRedirect(output, "/files");
    }

    @Test
    void getFilesRedirectsUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/files", new ArrayList<>());

        verify(response).sendRedirect(output, "/");
    }

    @Test
    void getFilesReturnsFilesTemplateForAuthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/files", new ArrayList<>());

        verify(response).sendFile(output, "templates/files.html", "text/html");
    }

    @Test
    void sectionPagesReturnFilesTemplateForAuthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(true);

        for (String path : new String[] { "/trash", "/shared" }) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            handler.handleGet(output, path, new ArrayList<>());
            verify(response).sendFile(output, "templates/files.html", "text/html");
        }
    }

    @Test
    void sectionPagesRedirectUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);

        for (String path : new String[] { "/trash", "/trash/", "/shared", "/shared/" }) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            handler.handleGet(output, path, new ArrayList<>());
            verify(response).sendRedirect(output, "/");
        }
    }

    @Test
    void sectionPagesWithTrailingSlashRedirect() throws Exception {
        when(session.validateSession(null)).thenReturn(true);
        ByteArrayOutputStream trash = new ByteArrayOutputStream();
        ByteArrayOutputStream shared = new ByteArrayOutputStream();

        handler.handleGet(trash, "/trash/", new ArrayList<>());
        handler.handleGet(shared, "/shared/", new ArrayList<>());

        verify(response).sendRedirect(trash, "/trash");
        verify(response).sendRedirect(shared, "/shared");
    }

    @Test
    void unknownPathUnderTrashIsNotFound() throws Exception {
        when(session.validateSession(null)).thenReturn(true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/trash/something", new ArrayList<>());

        verify(response).sendTextResponse(output, "404 Not Found", "Not Found", "text/plain");
    }

    @Test
    void getRootReturnsLoginTemplateForUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/", new ArrayList<>());

        verify(response).sendFile(output, "templates/login.html", "text/html");
    }

    @Test
    void getUsernameRejectsUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/user/me/username", new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
    }

    @Test
    void getUsernameReturnsJson() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("cOoKiE: theme=dark; SESSION_ID=abc=123; locale=en");
        when(session.validateSession("abc=123")).thenReturn(true);
        when(session.getUsername("abc=123")).thenReturn("alice");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/user/me/username", request);

        verify(response).sendTextResponse(eq(output), eq("200 OK"), eq("{\"username\":\"alice\"}"), eq("application/json"));
    }

    @Test
    void postLogoutRejectsUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(body), output, "/api/user/me/logout", body.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
        verify(session, never()).logout(anyString());
    }

    @Test
    void postLogoutDeletesSessionsAndRedirects() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc=123");
        when(session.validateSession("abc=123")).thenReturn(true);
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(body), output, "/api/user/me/logout", body.length, request);

        verify(session).logout("abc=123");
        verify(response).sendRedirectWithCookie(output, "/", "SESSION_ID=; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=0");
    }

    @Test
    void getSessionDatabaseErrorReturns500() throws Exception {
        when(session.validateSession(null)).thenThrow(new SQLException("database unavailable"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/files", new ArrayList<>());

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to load session", "text/plain");
    }

    @Test
    void getUnknownRouteReturns404() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/missing", new ArrayList<>());

        verify(response).sendTextResponse(output, "404 Not Found", "Not Found", "text/plain");
    }

    @Test
    void servesPdfJsModules() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream pdfOutput = new ByteArrayOutputStream();
        ByteArrayOutputStream workerOutput = new ByteArrayOutputStream();

        handler.handleGet(pdfOutput, "/static/vendor/pdfjs/pdf.mjs", new ArrayList<>());
        handler.handleGet(workerOutput, "/static/vendor/pdfjs/pdf.worker.mjs", new ArrayList<>());

        verify(response).sendFile(pdfOutput, "static/vendor/pdfjs/pdf.mjs", "application/javascript");
        verify(response).sendFile(workerOutput, "static/vendor/pdfjs/pdf.worker.mjs", "application/javascript");
    }

    @Test
    void getFileApiRejectsInvalidId() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/not-an-id/view", request);

        verify(response).sendTextResponse(output, "404 Not Found", "File not found", "text/plain");
        verify(files, never()).createPreview(anyString(), anyLong());
    }

    @Test
    void getFolderApiRejectsMalformedNestedId() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/parent/7", request);

        verify(response).sendTextResponse(output, "404 Not Found", "Folder not found", "text/plain");
        verify(files, never()).getFolderContents(anyString(), anyLong());
    }

    @Test
    void getThumbnailReturnsGeneratedThumbnailWhenFound() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        Path thumbnail = Path.of("/storage/.thumbnails/7.jpg");
        when(files.createThumbnail("alice", 7L)).thenReturn(new FileService.Thumbnail(thumbnail, false));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/thumbnail", request);

        verify(response).sendInlineResponse(output, thumbnail, "thumbnail.jpg", "image/jpeg");
    }

    @Test
    void getThumbnailReturnsNotFoundWhenFileIsUnavailable() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(files.createThumbnail("alice", 7L)).thenReturn(null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/thumbnail", request);

        verify(response).sendTextResponse(output, "404 Not Found", "File not found", "text/plain");
    }

    @Test
    void getTrashThumbnailUsesTrashLookup() throws Exception {
        ArrayList<String> request = signedInRequest();
        Path thumbnail = Path.of("/storage/.thumbnails/7.jpg");
        when(files.createTrashThumbnail("alice", 7L)).thenReturn(new FileService.Thumbnail(thumbnail, false));
        when(files.createTrashThumbnail("alice", 8L)).thenReturn(null);
        ByteArrayOutputStream found = new ByteArrayOutputStream();
        ByteArrayOutputStream missing = new ByteArrayOutputStream();
        ByteArrayOutputStream invalid = new ByteArrayOutputStream();

        handler.handleGet(found, "/api/trash/7/thumbnail", request);
        handler.handleGet(missing, "/api/trash/8/thumbnail", request);
        handler.handleGet(invalid, "/api/trash/abc/thumbnail", request);

        verify(response).sendInlineResponse(found, thumbnail, "thumbnail.jpg", "image/jpeg");
        verify(response).sendTextResponse(missing, "404 Not Found", "File not found", "text/plain");
        verify(response).sendTextResponse(invalid, "404 Not Found", "File not found", "text/plain");
        verify(files, never()).createThumbnail(anyString(), anyLong());
    }

    @Test
    void getTrashThumbnailRejectsUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/trash/7/thumbnail", new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
        verify(files, never()).createTrashThumbnail(anyString(), anyLong());
    }

    @Test
    void getViewReturnsPreviewWhenFound() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        Path preview = Path.of("/storage/preview.txt");
        when(files.createPreview("alice", 7L)).thenReturn(new FileService.Download(preview, "preview.txt", "text/plain", false));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/view", request);

        verify(response).sendInlineResponse(output, preview, "preview.txt", "text/plain");
    }

    @Test
    void getViewReturnsNotFoundWhenPreviewIsUnavailable() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(files.createPreview("alice", 7L)).thenReturn(null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/view", request);

        verify(response).sendTextResponse(output, "404 Not Found", "File not found", "text/plain");
    }

    @Test
    void getParentReturnsParentPathJson() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        ArrayList<java.util.Map<String, Object>> parentPath = new ArrayList<>();
        java.util.Map<String, Object> segment = new java.util.LinkedHashMap<>();
        segment.put("id", "3");
        segment.put("name", "Photos");
        parentPath.add(segment);
        when(files.getParentFolderPath("alice", 7L)).thenReturn(parentPath);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/parent", request);

        verify(response).sendTextResponse(output, "200 OK", "[{\"id\":\"3\",\"name\":\"Photos\"}]", "application/json");
    }

    @Test
    void getParentReturnsNotFoundForRootOrMissingFolder() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(files.getParentFolderPath("alice", 7L)).thenReturn(null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/files/7/parent", request);

        verify(response).sendTextResponse(output, "404 Not Found", "Folder not found", "text/plain");
    }

    @Test
    void postRejectsNegativeContentLength() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[0]), output, "/api/auth/login", -1, new ArrayList<>());

        verify(response).sendTextResponse(output, "400 Bad Request", "Invalid content length", "text/plain");
    }

    @Test
    void postRejectsIncompleteJsonBody() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(body), output, "/api/auth/login", body.length + 1, new ArrayList<>());

        verify(response).sendTextResponse(output, "400 Bad Request", "Incomplete request body", "text/plain");
    }

    @Test
    void postRejectsMalformedJson() throws Exception {
        byte[] body = "{".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(body), output, "/api/auth/login", body.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "400 Bad Request", "Invalid folder request", "text/plain");
    }

    @Test
    void loginSuccessCreatesSessionAndSetsCookie() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\",\"rememberMe\":true}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(auth.login("alice", "password1")).thenReturn(AuthService.AuthResult.SUCCESS);
        when(session.createSession("alice", true)).thenReturn("session-token");
        when(config.getPersistentCookieMaxAge()).thenReturn(86400);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/login", bytes.length, new ArrayList<>());

        verify(response).sendTextResponseWithCookie(
                eq(output),
                eq("200 OK"),
                eq("Received"),
                eq("SESSION_ID=session-token; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=86400"),
                eq("text/plain"));
    }

    @Test
    void registrationSuccessCreatesSessionAndReturnsCreated() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\",\"confirmPassword\":\"password1\",\"rememberMe\":false}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(auth.register("alice", "password1", "password1")).thenReturn(AuthService.AuthResult.SUCCESS);
        when(session.createSession("alice", false)).thenReturn("session-token");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/register", bytes.length, new ArrayList<>());

        verify(response).sendTextResponseWithCookie(
                eq(output),
                eq("201 Created"),
                eq("Created"),
                eq("SESSION_ID=session-token; Path=/; HttpOnly; Secure; SameSite=Lax"),
                eq("text/plain"));
    }

    @Test
    void loginOverHttpDoesNotSetSecureCookie() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\",\"rememberMe\":false}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(config.getHttpsEnabled()).thenReturn(false);
        when(auth.login("alice", "password1")).thenReturn(AuthService.AuthResult.SUCCESS);
        when(session.createSession("alice", false)).thenReturn("session-token");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/login", bytes.length, new ArrayList<>());

        verify(response).sendTextResponseWithCookie(
                eq(output),
                eq("200 OK"),
                eq("Received"),
                eq("SESSION_ID=session-token; Path=/; HttpOnly; SameSite=Lax"),
                eq("text/plain"));
    }

    @Test
    void loginInvalidInputAndCredentialsReturnCorrectResponses() throws Exception {
        String invalidBody = "{\"username\":null,\"password\":null}";
        byte[] invalidBytes = invalidBody.getBytes(StandardCharsets.UTF_8);
        when(auth.login(null, null)).thenReturn(AuthService.AuthResult.INVALID_INPUT);
        ByteArrayOutputStream invalidOutput = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(invalidBytes), invalidOutput, "/api/auth/login", invalidBytes.length, new ArrayList<>());

        verify(response).sendTextResponse(invalidOutput, "401 Unauthorized", "Username and/or password is incorrect", "text/plain");

        String credentialsBody = "{\"username\":\"alice\",\"password\":\"wrongpass\"}";
        byte[] credentialsBytes = credentialsBody.getBytes(StandardCharsets.UTF_8);
        when(auth.login("alice", "wrongpass")).thenReturn(AuthService.AuthResult.INVALID_CREDENTIALS);
        ByteArrayOutputStream credentialsOutput = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(credentialsBytes), credentialsOutput, "/api/auth/login", credentialsBytes.length, new ArrayList<>());

        verify(response).sendTextResponse(credentialsOutput, "401 Unauthorized", "Username and/or password is incorrect", "text/plain");
    }

    @Test
    void loginSessionCreationFailureReturns500() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\"}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(auth.login("alice", "password1")).thenReturn(AuthService.AuthResult.SUCCESS);
        when(session.createSession("alice", false)).thenReturn(null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/login", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to create session", "text/plain");
    }

    @Test
    void registrationReturnsConflictForExistingUsername() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\",\"confirmPassword\":\"password1\"}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(auth.register("alice", "password1", "password1")).thenReturn(AuthService.AuthResult.USERNAME_ALREADY_EXISTS);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/register", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "409 Conflict", "Username already exists", "text/plain");
    }

    @Test
    void authDatabaseFailureReturns500() throws Exception {
        String body = "{\"username\":\"alice\",\"password\":\"password1\"}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(auth.login("alice", "password1")).thenThrow(new SQLException("database unavailable"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/login", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to authenticate user", "text/plain");
    }

    @Test
    void createFolderMapsEveryResult() throws Exception {
        for (FileService.FolderCreationResult result : FileService.FolderCreationResult.values()) {
            ArrayList<String> request = new ArrayList<>();
            request.add("Cookie: SESSION_ID=abc");
            when(session.validateSession("abc")).thenReturn(true);
            when(session.getUsername("abc")).thenReturn("alice");
            when(files.getRootFolderId("alice")).thenReturn(1L);
            when(files.createFolder("alice", 1L, "New Folder")).thenReturn(result);
            byte[] bytes = "{\"name\":\"New Folder\"}".getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream output = new ByteArrayOutputStream();

            handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/files/create", bytes.length, request);

            switch (result) {
                case CREATED -> verify(response).sendTextResponse(output, "201 Created", "Created", "text/plain");
                case INVALID_NAME -> verify(response).sendTextResponse(output, "400 Bad Request", "Invalid folder name", "text/plain");
                case PARENT_NOT_FOUND -> verify(response).sendTextResponse(output, "404 Not Found", "Folder not found", "text/plain");
                case ALREADY_EXISTS -> verify(response).sendTextResponse(output, "409 Conflict", "A folder with that name already exists", "text/plain");
            }
        }
    }

    @Test
    void createFolderRejectsUnauthenticatedRequest() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        byte[] bytes = "{\"name\":\"New Folder\"}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/files/create", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
        verify(files, never()).createFolder(anyString(), anyLong(), nullable(String.class));
    }

    @Test
    void createFolderRejectsInvalidNestedId() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        byte[] bytes = "{\"name\":\"New Folder\"}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/files/not-an-id/create", bytes.length, request);

        verify(response).sendTextResponse(output, "404 Not Found", "Folder not found", "text/plain");
    }

    @Test
    void renameItemMapsEveryResult() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        byte[] bytes = "{\"name\":\"Renamed\"}".getBytes(StandardCharsets.UTF_8);

        for (FileService.RenameResult result : FileService.RenameResult.values()) {
            when(files.renameItem("alice", 12L, "Renamed")).thenReturn(result);
            ByteArrayOutputStream output = new ByteArrayOutputStream();

            handler.handlePatch(new ByteArrayInputStream(bytes), output, "/api/files/12", bytes.length, request);

            switch (result) {
                case RENAMED -> verify(response).sendTextResponse(output, "200 OK", "Renamed", "text/plain");
                case INVALID_NAME -> verify(response).sendTextResponse(output, "400 Bad Request", "Invalid file or folder name", "text/plain");
                case FILE_NOT_FOUND -> verify(response).sendTextResponse(output, "404 Not Found", "File or folder not found", "text/plain");
                case ALREADY_EXISTS -> verify(response).sendTextResponse(output, "409 Conflict", "A file or folder with that name already exists", "text/plain");
            }
        }
    }

    @Test
    void renameRejectsUnauthenticatedRequest() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        byte[] bytes = "{\"name\":\"Renamed\"}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePatch(new ByteArrayInputStream(bytes), output, "/api/files/12", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
        verify(files, never()).renameItem(anyString(), anyLong(), nullable(String.class));
    }

    @Test
    void uploadRejectsOversizedRequest() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(config.getMaxUploadFileSize()).thenReturn(10L);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[11]), output, "/api/files/upload", 11, request);

        verify(response).sendTextResponse(output, "413 Content Too Large", "File exceeds the configured upload size limit", "text/plain");
        verify(files, never()).uploadFile(anyString(), nullable(Long.class), any(), any(), anyLong(), nullable(String.class), nullable(Instant.class));
    }

    @Test
    void uploadRejectsInvalidEncodedPath() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: %");
        when(session.validateSession("abc")).thenReturn(true);
        when(config.getMaxUploadFileSize()).thenReturn(100L);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "400 Bad Request", "Invalid upload path", "text/plain");
        verify(files, never()).uploadFile(anyString(), nullable(Long.class), any(), any(), anyLong(), nullable(String.class), nullable(Instant.class));
    }

    @Test
    void uploadMapsDatabaseError() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("x-upload-path: file.txt");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100L);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1L), eq(null), eq(null))).thenThrow(new SQLException("database unavailable"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to upload file", "text/plain");
    }

    @Test
    void handleRequestParsesHttpLinesAndDispatchesGet() throws Exception {
        Socket socket = mock(Socket.class);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] request = "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(request));
        when(socket.getOutputStream()).thenReturn(output);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());
        when(session.validateSession(null)).thenReturn(false);

        handler.handleRequest(socket);

        verify(response).sendFile(output, "templates/login.html", "text/html");
    }

    @Test
    void uploadPassesClientModifiedTimeAndIgnoresInvalidOrFutureValues() throws Exception {
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100L);
        when(files.uploadFile(anyString(), nullable(Long.class), any(), any(), anyLong(), nullable(String.class), nullable(Instant.class)))
                .thenReturn(FileService.UploadResult.UPLOADED);

        String[] headerValues = { "1700000000000", "not-a-number", "-5", String.valueOf(Instant.now().plusSeconds(3600).toEpochMilli()) };
        Instant[] expected = { Instant.ofEpochMilli(1700000000000L), null, null, null };
        for (int i = 0; i < headerValues.length; i++) {
            ArrayList<String> request = new ArrayList<>();
            request.add("Cookie: SESSION_ID=abc");
            request.add("X-Upload-Path: file" + i + ".txt");
            request.add("X-Upload-Modified: " + headerValues[i]);

            handler.handlePost(new ByteArrayInputStream(new byte[1]), new ByteArrayOutputStream(), "/api/files/upload", 1, request);

            verify(files).uploadFile(eq("alice"), eq(null), eq("file" + i + ".txt"), any(), eq(1L), eq(null), eq(expected[i]));
        }
    }

    @Test
    void uploadAcceptsSizesPastTheIntRange() throws Exception {
        long tenGibibytes = 10L * 1024 * 1024 * 1024;
        ArrayList<String> request = signedInRequest();
        request.add("X-Upload-Path: big.bin");
        when(config.getMaxUploadFileSize()).thenReturn(tenGibibytes);
        when(files.uploadFile(anyString(), nullable(Long.class), any(), any(), anyLong(), nullable(String.class), nullable(Instant.class)))
                .thenReturn(FileService.UploadResult.UPLOADED);

        ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
        handler.handlePost(new ByteArrayInputStream(new byte[0]), uploaded, "/api/files/upload", tenGibibytes, request);
        verify(files).uploadFile(eq("alice"), eq(null), eq("big.bin"), any(), eq(tenGibibytes), eq(null), eq(null));
        verify(response).sendTextResponse(uploaded, "201 Created", "Uploaded", "text/plain");

        ByteArrayOutputStream tooLarge = new ByteArrayOutputStream();
        handler.handlePost(new ByteArrayInputStream(new byte[0]), tooLarge, "/api/files/upload", tenGibibytes + 1, request);
        verify(response).sendTextResponse(tooLarge, "413 Content Too Large", "File exceeds the configured upload size limit", "text/plain");
    }

    @Test
    void jsonBodiesOverTheCapAreRejectedBeforeBeingReadOrAuthenticated() throws Exception {
        for (String path : new String[] { "/api/auth/login", "/api/auth/register", "/api/files/create" }) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ByteArrayInputStream body = new ByteArrayInputStream(new byte[MAX_JSON_BODY_SIZE + 1]);

            handler.handlePost(body, output, path, MAX_JSON_BODY_SIZE + 1, new ArrayList<>());

            verify(response).sendTextResponse(output, "413 Content Too Large", "Request body too large", "text/plain");
            assertEquals(MAX_JSON_BODY_SIZE + 1, body.available(), path + " read the body");
        }

        ByteArrayOutputStream patch = new ByteArrayOutputStream();
        handler.handlePatch(new ByteArrayInputStream(new byte[0]), patch, "/api/files/5", 10L * 1024 * 1024 * 1024, new ArrayList<>());
        verify(response).sendTextResponse(patch, "413 Content Too Large", "Request body too large", "text/plain");
        verify(session, never()).validateSession(any());
    }

    @Test
    void jsonBodyAtTheCapIsAccepted() throws Exception {
        // A valid JSON object padded with spaces to exactly the cap
        String json = "{}" + " ".repeat(MAX_JSON_BODY_SIZE - 2);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        when(auth.login(null, null)).thenReturn(AuthService.AuthResult.INVALID_INPUT);

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/api/auth/login", bytes.length, new ArrayList<>());

        // Read and parsed, then rejected for its missing credentials rather than for its size
        verify(response).sendTextResponse(output, "401 Unauthorized", "Username and/or password is incorrect", "text/plain");
    }

    @Test
    void uploadMapsStorageError() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: file.txt");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100L);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1L), eq(null), eq(null))).thenThrow(new IOException("disk unavailable"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to store uploaded file", "text/plain");
    }

    @Test
    void uploadMapsIncompleteRequestBody() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: file.txt");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100L);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1L), eq(null), eq(null))).thenThrow(new EOFException("missing bytes"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "400 Bad Request", "Incomplete upload request body", "text/plain");
    }

    @Test
    void postUnknownRouteReturns404() throws Exception {
        String body = "{\"value\":1}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(bytes), output, "/unknown", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "404 Not Found", "Not Found", "text/plain");
    }

    @Test
    void moveToTrashTrashesItem() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.trashItem("alice", 12L)).thenReturn(true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleDelete(output, "/api/files/12", request);

        verify(response).sendTextResponse(output, "200 OK", "Moved to trash", "text/plain");
    }

    @Test
    void moveToTrashReturns404ForUnknownOrInvalidItem() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.trashItem("alice", 12L)).thenReturn(false);
        ByteArrayOutputStream unknownOutput = new ByteArrayOutputStream();
        ByteArrayOutputStream invalidOutput = new ByteArrayOutputStream();

        handler.handleDelete(unknownOutput, "/api/files/12", request);
        handler.handleDelete(invalidOutput, "/api/files/abc", request);

        verify(response).sendTextResponse(unknownOutput, "404 Not Found", "File or folder not found", "text/plain");
        verify(response).sendTextResponse(invalidOutput, "404 Not Found", "File or folder not found", "text/plain");
    }

    @Test
    void moveToTrashRejectsUnauthenticatedUser() throws Exception {
        when(session.validateSession(null)).thenReturn(false);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleDelete(output, "/api/files/12", new ArrayList<>());

        verify(response).sendTextResponse(output, "401 Unauthorized", "Unauthorized", "text/plain");
        verify(files, never()).trashItem(anyString(), anyLong());
    }

    @Test
    void getTrashReturnsJson() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.getTrash("alice")).thenReturn(new ArrayList<>());
        when(files.getTrashRetentionDays()).thenReturn(7L);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/trash", request);

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(response).sendTextResponse(eq(output), eq("200 OK"), body.capture(), eq("application/json"));
        JsonObject trash = (JsonObject) Jsoner.deserialize(body.getValue());
        assertEquals(new java.math.BigDecimal(7), trash.get("retentionDays"));
        assertEquals(new JsonArray(), trash.get("items"));
    }

    @Test
    void restoreMapsResults() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.restoreItem("alice", 5L)).thenReturn(FileService.RestoreResult.RESTORED);
        when(files.restoreItem("alice", 6L)).thenReturn(FileService.RestoreResult.NOT_FOUND);
        when(files.restoreItem("alice", 7L)).thenReturn(FileService.RestoreResult.ALREADY_EXISTS);
        ByteArrayOutputStream restored = new ByteArrayOutputStream();
        ByteArrayOutputStream notFound = new ByteArrayOutputStream();
        ByteArrayOutputStream conflict = new ByteArrayOutputStream();

        postEmptyJson(restored, "/api/trash/5/restore", request);
        postEmptyJson(notFound, "/api/trash/6/restore", request);
        postEmptyJson(conflict, "/api/trash/7/restore", request);

        verify(response).sendTextResponse(restored, "200 OK", "Restored", "text/plain");
        verify(response).sendTextResponse(notFound, "404 Not Found", "Item not found in trash", "text/plain");
        verify(response).sendTextResponse(conflict, "409 Conflict", "A file or folder with that name already exists", "text/plain");
    }

    @Test
    void deleteFromTrashAndEmptyTrash() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.deleteFromTrash("alice", 5L)).thenReturn(true);
        when(files.deleteFromTrash("alice", 6L)).thenReturn(false);
        ByteArrayOutputStream deleted = new ByteArrayOutputStream();
        ByteArrayOutputStream notFound = new ByteArrayOutputStream();
        ByteArrayOutputStream emptied = new ByteArrayOutputStream();

        handler.handleDelete(deleted, "/api/trash/5", request);
        handler.handleDelete(notFound, "/api/trash/6", request);
        handler.handleDelete(emptied, "/api/trash", request);

        verify(response).sendTextResponse(deleted, "200 OK", "Deleted permanently", "text/plain");
        verify(response).sendTextResponse(notFound, "404 Not Found", "Item not found in trash", "text/plain");
        verify(response).sendTextResponse(emptied, "200 OK", "Trash emptied", "text/plain");
        verify(files).emptyTrash("alice");
    }

    @Test
    void trashDatabaseErrorReturns500() throws Exception {
        ArrayList<String> request = signedInRequest();
        when(files.trashItem("alice", 12L)).thenThrow(new SQLException("down"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleDelete(output, "/api/files/12", request);

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to move to trash", "text/plain");
    }

    @Test
    void renameRejectsInvalidJsonBody() throws Exception {
        byte[] bytes = "not json".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePatch(new ByteArrayInputStream(bytes), output, "/api/files/12", bytes.length, new ArrayList<>());

        verify(response).sendTextResponse(output, "400 Bad Request", "Invalid folder request", "text/plain");
        verify(files, never()).renameItem(anyString(), anyLong(), nullable(String.class));
    }

    @Test
    void oldPostRoutesNoLongerExist() throws Exception {
        ArrayList<String> request = signedInRequest();
        ByteArrayOutputStream rename = new ByteArrayOutputStream();
        ByteArrayOutputStream trash = new ByteArrayOutputStream();

        postEmptyJson(rename, "/api/files/12/rename", request);
        postEmptyJson(trash, "/api/files/12/trash", request);

        verify(response).sendTextResponse(rename, "404 Not Found", "Not Found", "text/plain");
        verify(response).sendTextResponse(trash, "404 Not Found", "Not Found", "text/plain");
        verify(files, never()).trashItem(anyString(), anyLong());
    }

    @Test
    void handleRequestDispatchesDeleteAndRejectsUnknownMethods() throws Exception {
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(files.trashItem("alice", 12L)).thenReturn(true);

        ByteArrayOutputStream deleteOutput = new ByteArrayOutputStream();
        handler.handleRequest(socketFor("DELETE /api/files/12 HTTP/1.1\r\nCookie: SESSION_ID=abc\r\n\r\n", deleteOutput));
        verify(response).sendTextResponse(deleteOutput, "200 OK", "Moved to trash", "text/plain");

        ByteArrayOutputStream putOutput = new ByteArrayOutputStream();
        handler.handleRequest(socketFor("PUT /api/files/12 HTTP/1.1\r\n\r\n", putOutput));
        verify(response).sendTextResponse(putOutput, "405 Method Not Allowed", "Method Not Allowed", "text/plain");
    }

    private Socket socketFor(String rawRequest, ByteArrayOutputStream output) throws Exception {
        Socket socket = mock(Socket.class);
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(rawRequest.getBytes(StandardCharsets.US_ASCII)));
        when(socket.getOutputStream()).thenReturn(output);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());
        return socket;
    }

    private ArrayList<String> signedInRequest() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        return request;
    }

    private void postEmptyJson(ByteArrayOutputStream output, String path, ArrayList<String> request) throws Exception {
        byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
        handler.handlePost(new ByteArrayInputStream(bytes), output, path, bytes.length, request);
    }

}
