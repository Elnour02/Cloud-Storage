package io.github.elnour02.cloudstorage.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResponseServiceTest {

    private record Response(String headers, byte[] body) {}

    private final ResponseService responseService = new ResponseService();

    @Test
    void sendsTextResponseWithUtf8BodyAndByteContentLength() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String message = "café";

        responseService.sendTextResponse(output, "200 OK", message, "text/plain");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(response.headers().contains("Content-Type: text/plain; charset=UTF-8\r\n"));
        assertTrue(response.headers().contains("Content-Length: " + message.getBytes(StandardCharsets.UTF_8).length + "\r\n"));
        assertEquals(message, new String(response.body(), StandardCharsets.UTF_8));
    }

    @Test
    void sendsTextResponseWithCookieHeader() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendTextResponseWithCookie(output, "201 Created", "Created", "SESSION_ID=token; HttpOnly", "text/plain");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 201 Created\r\n"));
        assertTrue(response.headers().contains("Set-Cookie: SESSION_ID=token; HttpOnly\r\n"));
        assertTrue(response.headers().contains("Content-Length: " + "Created".getBytes(StandardCharsets.UTF_8).length + "\r\n"));
        assertEquals("Created", new String(response.body(), StandardCharsets.UTF_8));
    }

    @Test
    void sendsRedirectWithLocationAndEmptyBody() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendRedirect(output, "/files");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 302 Found\r\n"));
        assertTrue(response.headers().contains("Location: /files\r\n"));
        assertTrue(response.headers().contains("Content-Length: 0\r\n"));
        assertArrayEquals(new byte[0], response.body());
    }

    @Test
    void sendsDownloadWithEncodedFilenameAndFileBytes(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("download.bin");
        byte[] fileBytes = {0, 1, 2, 10, 13, -1};
        Files.write(file, fileBytes);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendDownloadResponse(output, file, "résumé final.txt", "application/octet-stream");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(response.headers().contains("Content-Disposition: attachment; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.txt\r\n"));
        assertTrue(response.headers().contains("Content-Length: " + fileBytes.length + "\r\n"));
        assertTrue(response.headers().contains("X-Content-Type-Options: nosniff\r\n"));
        assertArrayEquals(fileBytes, response.body());
    }

    @Test
    void sendsStreamingDownloadAsChunkedBodyWithTerminator() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendStreamingDownloadResponse(output, "Photos.zip", "application/zip", out -> {
            out.write("hello ".getBytes(StandardCharsets.US_ASCII));
            out.write("world".getBytes(StandardCharsets.US_ASCII));
            out.close();
        });

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(response.headers().contains("Transfer-Encoding: chunked\r\n"));
        assertTrue(response.headers().contains("Content-Disposition: attachment; filename*=UTF-8''Photos.zip\r\n"));
        assertFalse(response.headers().contains("Content-Length"));
        assertEquals("b\r\nhello world\r\n0\r\n\r\n", new String(response.body(), StandardCharsets.US_ASCII));
    }

    @Test
    void streamingDownloadOmitsTerminatorWhenWriterFails() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendStreamingDownloadResponse(output, "Photos.zip", "application/zip", out -> {
            out.write("partial".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            throw new IOException("disk error");
        });

        assertEquals("7\r\npartial\r\n", new String(parse(output).body(), StandardCharsets.US_ASCII));
    }

    @Test
    void sendsInlinePreviewWithSecurityHeadersAndFileBytes(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("preview.txt");
        byte[] fileBytes = "preview data".getBytes(StandardCharsets.UTF_8);
        Files.write(file, fileBytes);
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendInlineResponse(output, file, "preview.txt", "text/plain");

        Response response = parse(output);
        assertTrue(response.headers().contains("Content-Disposition: inline; filename*=UTF-8''preview.txt\r\n"));
        assertTrue(response.headers().contains("Content-Security-Policy: sandbox; default-src 'none'\r\n"));
        assertTrue(response.headers().contains("X-Content-Type-Options: nosniff\r\n"));
        assertTrue(response.headers().contains("Content-Length: " + fileBytes.length + "\r\n"));
        assertArrayEquals(fileBytes, response.body());
    }

    @Test
    void sendsExistingStaticResource() throws Exception {
        String resourceName = "templates/login.html";
        byte[] expectedBody;
        try (InputStream resource = ResponseService.class.getClassLoader().getResourceAsStream(resourceName)) {
            assertNotNull(resource);
            expectedBody = resource.readAllBytes();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendFile(output, resourceName, "text/html");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 200 OK\r\n"));
        assertTrue(response.headers().contains("Content-Type: text/html\r\n"));
        assertTrue(response.headers().contains("Content-Length: " + expectedBody.length + "\r\n"));
        assertArrayEquals(expectedBody, response.body());
    }

    @Test
    void returnsNotFoundForMissingStaticResource() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        responseService.sendFile(output, "missing-resource.html", "text/html");

        Response response = parse(output);
        assertTrue(response.headers().startsWith("HTTP/1.1 404 Not Found\r\n"));
        assertTrue(response.headers().contains("Content-Type: text/plain; charset=UTF-8\r\n"));
        assertEquals("Not Found", new String(response.body(), StandardCharsets.UTF_8));
    }

    // Splits a raw HTTP response into its header block and body bytes
    private static Response parse(ByteArrayOutputStream output) {
        byte[] bytes = output.toByteArray();
        byte[] separator = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        int separatorIndex = indexOf(bytes, separator);
        assertTrue(separatorIndex >= 0, "HTTP response must contain the header/body separator");

        String headers = new String(bytes, 0, separatorIndex, StandardCharsets.US_ASCII);
        byte[] body = new byte[bytes.length - separatorIndex - separator.length];
        System.arraycopy(bytes, separatorIndex + separator.length, body, 0, body.length);
        return new Response(headers, body);
    }

    private static int indexOf(byte[] bytes, byte[] target) {
        for (int i = 0; i <= bytes.length - target.length; i++) {
            boolean matches = true;
            for (int j = 0; j < target.length; j++) {
                if (bytes[i + j] != target[j]) {
                    matches = false;
                    break;
                }
            }
            if (matches)
                return i;
        }
        return -1;
    }
    
}
