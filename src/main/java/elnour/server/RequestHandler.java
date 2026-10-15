package elnour.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

import elnour.auth.AuthResult;
import elnour.auth.AuthService;

public class RequestHandler {

    private final HttpResponse httpResp;
    private final AuthService authServ;

    public RequestHandler(HttpResponse httpResp, AuthService authServ) {
        this.httpResp = httpResp;
        this.authServ = authServ;
    }

    public void handleRequest(Socket socket) {
        try (Socket s = socket;
            InputStream is = s.getInputStream();
            OutputStream os = s.getOutputStream()) {

            String[] request = new String[50];
            int i = 0;
            
            String line;
            int contentLength = 0;
                
            while ((line = readHttpLine(is)) != null) {
                if (line.isEmpty()) {
                    break;
                }

                request[i++] = line;

                if (line.toLowerCase(java.util.Locale.ROOT)
                        .startsWith("content-length:")) {
                    contentLength = Integer.parseInt(
                        line.substring("content-length:".length()).trim()
                    );
                }
            }

            String firstLine = request[0];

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

            for (int j = 0; j < request.length; j++) {
                if (request[j] != null)
                    System.out.println(request[j]);
            }

            if (requestMethod.equalsIgnoreCase("GET")) {
                if (path.equals("/"))
                    httpResp.sendFile(os, "templates/login.html", "text/html");

                else if (path.equals("/static/login.css"))
                    httpResp.sendFile(os, "static/login.css", "text/css");

                else if (path.equals("/static/login.js"))
                    httpResp.sendFile(os, "static/login.js", "application/javascript");

                else
                    httpResp.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
            }

            else if (requestMethod.equalsIgnoreCase("POST")) {
                byte[] payloadBytes = is.readNBytes(contentLength);

                if (payloadBytes.length != contentLength) {
                    httpResp.sendTextResponse(
                        os,
                        "400 Bad Request",
                        "Incomplete request body",
                        "text/plain"
                    );
                    return;
                }

                String payload = new String(payloadBytes, StandardCharsets.UTF_8);
                Object parsedPayload = JSONValue.parse(payload);

                if (path.equals("/api/auth/login") || path.equals("/api/auth/register")) {
                    boolean isRegistration = path.equals("/api/auth/register");

                    if (!(parsedPayload instanceof JSONObject jsonObject)) {
                        httpResp.sendTextResponse(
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

                    AuthResult authResult = authServ.authenticateUser(isRegistration, username, password, confirmPassword);

                    switch (authResult) {
                        case SUCCESS:
                            httpResp.sendTextResponse(
                                    os,
                                    isRegistration ? "201 Created" : "200 OK",
                                    isRegistration ? "Created" : "Received",
                                    "text/plain"
                            );
                            break;

                        case INVALID_INPUT:
                            httpResp.sendTextResponse(
                                    os,
                                    isRegistration ? "400 Bad Request" : "401 Unauthorized",
                                    isRegistration ? "Bad Request" : "Username and/or password is incorrect",
                                    "text/plain"
                            );
                            break;

                        case USERNAME_ALREADY_EXISTS:
                            httpResp.sendTextResponse(os, "409 Conflict", "Username already exists", "text/plain");
                            break;

                        case INTERNAL_ERROR:
                            httpResp.sendTextResponse(os, "500 Internal Server Error", "Internal server error", "text/plain");
                            break;

                        case INVALID_CREDENTIALS:
                            httpResp.sendTextResponse(os, "401 Unauthorized", "Username and/or password is incorrect", "text/plain");
                            break;
                    }
                }
                else
                    httpResp.sendTextResponse(os, "404 Not Found", "Not Found", "text/plain");
            }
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

}
