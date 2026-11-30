package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.NETWORK;

final class Mailbox {

    private static final String SMTP_HOST = "mailpit";
    private static final String SMTP_PORT = "1025";
    private static final int HTTP_PORT = 8025;
    private static final Pattern LINK = Pattern.compile("https?://\\S+/login-actions/action-token\\?\\S+");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static final GenericContainer<?> MAILPIT = new GenericContainer<>(System.getProperty("mailpit.image"))
            .withNetwork(NETWORK)
            .withNetworkAliases(SMTP_HOST)
            .withExposedPorts(HTTP_PORT)
            .waitingFor(Wait.forListeningPort());

    static {
        MAILPIT.start();
    }

    private Mailbox() {
    }

    static void deliverTo(TempRealmBase realm) {
        realm.useSmtp(SMTP_HOST, SMTP_PORT);
    }

    record Mail(String subject, String text) {

        String link() {
            Matcher matcher = LINK.matcher(text);
            if (!matcher.find()) {
                throw new AssertionError("The mail has no reset link: " + text);
            }
            return matcher.group();
        }
    }

    static List<Mail> mailsTo(String address) {
        try {
            JsonNode found = get("/api/v1/search?query=" + URLEncoder.encode("to:" + address, StandardCharsets.UTF_8));
            List<Mail> mails = new ArrayList<>();
            for (JsonNode message : found.get("messages")) {
                JsonNode detail = get("/api/v1/message/" + message.get("ID").asText());
                mails.add(new Mail(detail.get("Subject").asText(), detail.get("Text").asText()));
            }
            return mails;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode get(String path) throws IOException, InterruptedException {
        URI uri = URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(HTTP_PORT) + path);
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("The mail server answered " + response.statusCode() + ": " + response.body());
        }
        return JSON.readTree(response.body());
    }
}
