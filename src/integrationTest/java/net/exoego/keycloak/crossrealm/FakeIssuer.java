package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

final class FakeIssuer implements AutoCloseable {

    private static final Pattern AMPERSAND = Pattern.compile("&");

    private final HttpServer server;
    private final int port;
    private final String clientId;
    private final String subject;
    private volatile String nonce;

    FakeIssuer(int port, String clientId, String subject) {
        this.port = port;
        this.clientId = clientId;
        this.subject = subject;
        try {
            server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/auth", this::authorize);
        server.createContext("/token", this::token);
        server.start();
    }

    String authorizationUrl() {
        return "http://localhost:" + port + "/auth";
    }

    String tokenUrl() {
        return "http://host.testcontainers.internal:" + port + "/token";
    }

    private void authorize(HttpExchange exchange) throws IOException {
        Map<String, String> query = new HashMap<>();
        AMPERSAND.splitAsStream(exchange.getRequestURI().getRawQuery()).forEach(pair -> {
            int equals = pair.indexOf('=');
            query.put(decode(pair.substring(0, equals)), decode(pair.substring(equals + 1)));
        });
        nonce = query.get("nonce");
        String back = query.get("redirect_uri") + (query.get("redirect_uri").contains("?") ? "&" : "?")
                + "code=a-code&state=" + URLEncoder.encode(query.get("state"), StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Location", back);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private void token(HttpExchange exchange) throws IOException {
        exchange.getRequestBody().readAllBytes();
        long now = Instant.now().getEpochSecond();
        String payload = "{\"iss\":\"http://fake-issuer\",\"aud\":\"" + clientId + "\",\"sub\":\"" + subject
                + "\",\"iat\":" + now + ",\"exp\":" + (now + 300)
                + (nonce == null ? "" : ",\"nonce\":\"" + nonce + "\"") + "}";
        String idToken = encode("{\"alg\":\"none\"}") + "." + encode(payload) + ".";
        byte[] body = ("{\"access_token\":\"an-access-token\",\"token_type\":\"Bearer\",\"expires_in\":300,"
                + "\"id_token\":\"" + idToken + "\"}").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
