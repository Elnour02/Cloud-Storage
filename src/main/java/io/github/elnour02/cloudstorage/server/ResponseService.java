package io.github.elnour02.cloudstorage.server;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class ResponseService {

    @FunctionalInterface
    public interface BodyWriter {
        void writeTo(OutputStream out) throws IOException;
    }

    // HTTP/1.1 chunked transfer encoding, for bodies whose length is not known up front (folder zips).
    // close() only flushes, so a writer closing its stream does not close the socket; finish() sends
    // the terminating zero-length chunk
    private static final class ChunkedOutputStream extends OutputStream {
        private static final byte[] CRLF = { '\r', '\n' };

        private final OutputStream out;

        ChunkedOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] { (byte) b }, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (len == 0)
                return;
            out.write((Integer.toHexString(len) + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(b, off, len);
            out.write(CRLF);
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            flush();
        }

        void finish() throws IOException {
            out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }

    public void sendFile(OutputStream os, String resourceName, String contentType) {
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
                    + "Content-Length: " + data.length + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.err.println("Send static file error: " + e);
        }
    }
    
    public void sendTextResponseWithCookie(OutputStream os, String status, String message, String cookie, String contentType) {

        try {
            byte[] body = message.getBytes(StandardCharsets.UTF_8);

            String headers =
                    "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Set-Cookie: " + cookie + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(headers.getBytes(StandardCharsets.US_ASCII));
            os.write(body);
            os.flush();

        } 
        catch (IOException e) {
            System.err.println("Send response error: " + e);
        }
    }

    public void sendTextResponse(OutputStream os, String status, String message, String contentType) {
        try {
            byte[] data = message.getBytes(StandardCharsets.UTF_8);

            String response =
                    "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: " + contentType + "; charset=UTF-8\r\n"
                    + "Content-Length: " + data.length + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.err.println("Send text response error: " + e);
        }
    }

    public void sendDownloadResponse(OutputStream os, Path filePath, String fileName, String contentType) {
        try (InputStream input = Files.newInputStream(filePath)) {
            long contentLength = Files.size(filePath);
            String response =
                    "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Disposition: attachment; filename*=UTF-8''" + encodeHeaderFilename(fileName) + "\r\n"
                    + "Content-Length: " + contentLength + "\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            input.transferTo(os);
            os.flush();
        }
        catch (IOException e) {
            System.err.println("Send file download error: " + e);
        }
    }

    public void sendStreamingDownloadResponse(OutputStream os, String fileName, String contentType, BodyWriter writer) {
        try {
            String response =
                    "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Disposition: attachment; filename*=UTF-8''" + encodeHeaderFilename(fileName) + "\r\n"
                    + "Transfer-Encoding: chunked\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            os.flush();

            ChunkedOutputStream chunked = new ChunkedOutputStream(os);
            writer.writeTo(new BufferedOutputStream(chunked, 64 * 1024));
            // Reached only if the writer succeeded: without the terminating chunk the client sees an
            // incomplete download instead of a truncated file that looks complete
            chunked.finish();
        }
        catch (IOException e) {
            System.err.println("Send streaming download error: " + e);
        }
    }

    // The sandbox CSP and nosniff stop a previewed user file (e.g. SVG or HTML) from running scripts in the app's origin
    public void sendInlineResponse(OutputStream os, Path filePath, String fileName, String contentType) {
        try (InputStream input = Files.newInputStream(filePath)) {
            long contentLength = Files.size(filePath);
            String response =
                    "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Disposition: inline; filename*=UTF-8''" + encodeHeaderFilename(fileName) + "\r\n"
                    + "Content-Length: " + contentLength + "\r\n"
                    + "Content-Security-Policy: sandbox; default-src 'none'\r\n"
                    + "X-Content-Type-Options: nosniff\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            input.transferTo(os);
            os.flush();
        }
        catch (IOException e) {
            System.err.println("Send file preview error: " + e);
        }
    }

    public void sendRedirect(OutputStream os, String location) {
        try {
            String response =
                    "HTTP/1.1 302 Found\r\n"
                    + "Location: " + location + "\r\n"
                    + "Content-Length: 0\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            os.flush();
        }
        catch (IOException e) {
            System.err.println("Send redirect error: " + e);
        }
    }

    public void sendRedirectWithCookie(OutputStream os, String location, String cookie) {
        try {
            String response =
                    "HTTP/1.1 302 Found\r\n"
                    + "Location: " + location + "\r\n"
                    + "Set-Cookie: " + cookie + "\r\n"
                    + "Content-Length: 0\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes(StandardCharsets.US_ASCII));
            os.flush();
        }
        catch (IOException e) {
            System.err.println("Send redirect error: " + e);
        }
    }

    // RFC 5987 encoding for filename*=: percent-encode every UTF-8 byte outside the allowed attr-char set
    private String encodeHeaderFilename(String fileName) {
        StringBuilder encoded = new StringBuilder();
        for (byte value : fileName.getBytes(StandardCharsets.UTF_8)) {
            int unsignedValue = value & 0xff;
            if ((unsignedValue >= 'a' && unsignedValue <= 'z')
                    || (unsignedValue >= 'A' && unsignedValue <= 'Z')
                    || (unsignedValue >= '0' && unsignedValue <= '9')
                    || "!#$&+-.^_`|~".indexOf(unsignedValue) >= 0) {
                encoded.append((char) unsignedValue);
            }
            else {
                encoded.append('%');
                encoded.append("0123456789ABCDEF".charAt(unsignedValue >>> 4));
                encoded.append("0123456789ABCDEF".charAt(unsignedValue & 0x0f));
            }
        }
        return encoded.toString();
    }
    
}
