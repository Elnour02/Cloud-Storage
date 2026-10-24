package elnour.server;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class ResponseService {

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

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.err.println("Send static file error: " + e);
        }
    }

    
    public void sendTextResponseWithCookie(
            OutputStream os,
            String status,
            String message,
            String cookie) {

        try {
            byte[] body = message.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8
            );

            String headers =
                    "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: text/plain; charset=UTF-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Set-Cookie: " + cookie + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(headers.getBytes(
                    java.nio.charset.StandardCharsets.US_ASCII
            ));
            os.write(body);
            os.flush();

        } catch (IOException e) {
            System.err.println("Send response error: " + e);
        }
    }

    public void sendTextResponse(OutputStream os, String status, String message, String contentType) {
        try {
            byte[] data = message.getBytes();

            String response =
                    "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: " + contentType + "\r\n"
                    + "Content-Length: " + data.length + "\r\n"
                    + "Connection: close\r\n"
                    + "\r\n";

            os.write(response.getBytes());
            os.write(data);
            os.flush();
        } 
        catch (IOException e) {
            System.err.println("Send text response error: " + e);
        }
    }
    
}
