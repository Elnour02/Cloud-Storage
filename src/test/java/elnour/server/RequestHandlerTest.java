package elnour.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import elnour.auth.AuthService;
import elnour.config.Config;
import elnour.file.FileService;
import elnour.session.SessionService;

class RequestHandlerTest {

    private Config config;
    private ResponseService response;
    private AuthService auth;
    private SessionService session;
    private FileService files;
    private RequestHandler handler;

    @BeforeEach
    void setUp() {
        config = mock(Config.class);
        response = mock(ResponseService.class);
        auth = mock(AuthService.class);
        session = mock(SessionService.class);
        files = mock(FileService.class);
        handler = new RequestHandler(config, response, auth, session, files);
    }

    @Test
    void parsesCookiesWithWhitespaceAndOtherCookies() {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: theme=dark; SESSION_ID=abc=123; locale=en");

        assertEquals("abc=123", handler.getCookieValue(request));
    }

    @Test
    void missingSessionCookieReturnsNull() {
        ArrayList<String> request = new ArrayList<>();
        request.add("COOKIE: theme=dark");

        assertNull(handler.getCookieValue(request));
    }

    @Test
    void parsesPositiveFolderIdsOnly() {
        assertEquals(42L, handler.parseFolderId("42"));
        assertNull(handler.parseFolderId("0"));
        assertNull(handler.parseFolderId("-7"));
        assertNull(handler.parseFolderId("abc"));
        assertNull(handler.parseFolderId(""));
    }

    @Test
    void parsesIdsFromFilePathsAndSuffixes() {
        assertEquals(12L, handler.parseIdFromPath("/api/files/12", null));
        assertEquals(12L, handler.parseIdFromPath("/api/files/12/view", "/view"));
        assertEquals(12L, handler.parseIdFromPath("/api/files/12/download", "/download"));
        assertNull(handler.parseIdFromPath("/api/files/not-an-id", null));
        assertNull(handler.parseIdFromPath("/other/12", null));
        assertNull(handler.parseIdFromPath("/api/files/12/edit", "/view"));
    }

    @Test
    void readsHttpLinesWithoutCarriageReturns() throws Exception {
        assertEquals("GET / HTTP/1.1", handler.readHttpLine(new ByteArrayInputStream("GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII))));
        assertNull(handler.readHttpLine(new ByteArrayInputStream(new byte[0])));
    }

    @Test
    void getHeaderValueIsCaseInsensitive() {
        ArrayList<String> request = new ArrayList<>();
        request.add("x-upload-path: folder%2Ffile.txt");

        assertEquals("folder%2Ffile.txt", handler.getHeaderValue(request, "X-Upload-Path"));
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
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handleGet(output, "/api/user/me/username", request);

        verify(response).sendTextResponse(eq(output), eq("200 OK"), eq("{\"username\":\"alice\"}"), eq("application/json"));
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
    void getViewReturnsPreviewWhenFound() throws Exception {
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
                eq("SESSION_ID=session-token; Path=/; HttpOnly; SameSite=Lax; Max-Age=86400"),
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
    void uploadRejectsOversizedRequest() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        when(session.validateSession("abc")).thenReturn(true);
        when(config.getMaxUploadFileSize()).thenReturn(10);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[11]), output, "/api/files/upload", 11, request);

        verify(response).sendTextResponse(output, "413 Content Too Large", "File exceeds the configured upload size limit", "text/plain");
        verify(files, never()).uploadFile(anyString(), nullable(Long.class), any(), any(), anyInt(), nullable(String.class));
    }

    @Test
    void uploadRejectsInvalidEncodedPath() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: %");
        when(session.validateSession("abc")).thenReturn(true);
        when(config.getMaxUploadFileSize()).thenReturn(100);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "400 Bad Request", "Invalid upload path", "text/plain");
        verify(files, never()).uploadFile(anyString(), nullable(Long.class), any(), any(), anyInt(), nullable(String.class));
    }

    @Test
    void uploadMapsDatabaseError() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: file.txt");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1), eq(null))).thenThrow(new SQLException("database unavailable"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        handler.handlePost(new ByteArrayInputStream(new byte[1]), output, "/api/files/upload", 1, request);

        verify(response).sendTextResponse(output, "500 Internal Server Error", "Unable to upload file", "text/plain");
    }

    @Test
    void uploadMapsStorageError() throws Exception {
        ArrayList<String> request = new ArrayList<>();
        request.add("Cookie: SESSION_ID=abc");
        request.add("X-Upload-Path: file.txt");
        when(session.validateSession("abc")).thenReturn(true);
        when(session.getUsername("abc")).thenReturn("alice");
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1), eq(null))).thenThrow(new IOException("disk unavailable"));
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
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(files.uploadFile(eq("alice"), eq(null), eq("file.txt"), any(), eq(1), eq(null))).thenThrow(new EOFException("missing bytes"));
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
}
