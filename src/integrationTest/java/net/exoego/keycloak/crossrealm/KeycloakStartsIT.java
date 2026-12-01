package net.exoego.keycloak.crossrealm;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.ADMIN;
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.KEYCLOAK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeycloakStartsIT {

    @Test
    void isHealthy() throws Exception {
        URI ready = URI.create("http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(9000) + "/health/ready");
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(ready).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
        }
    }

    @Test
    void hasTheJarOfThisBuildInTheProvidersDirectory() throws Exception {
        String listing = KEYCLOAK.execInContainer("ls", KeycloakEnvironment.PROVIDERS_DIR).getStdout();
        assertTrue(listing.lines().anyMatch(KeycloakEnvironment.PROVIDER_JAR.getName()::equals), listing);
    }

    @Test
    void storesTheRealmsInPostgres() throws Exception {
        String count = KeycloakEnvironment.POSTGRES.execInContainer("psql", "-U", "keycloak", "-d", "keycloak", "-tAc",
                "select count(*) from realm where name in ('entry', 'home-a', 'home-b')").getStdout();
        assertEquals("3", count.strip());
    }

    @Test
    void warnsOnceForEachExcludedEntryThatMatchesNoRealm() {
        List<String> warnings = excludedRealmWarnings();

        assertEquals(3, warnings.size(), warnings.toString());
        assertTrue(warnings.stream().anyMatch(line -> line.contains("\"home-a\"")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(line -> line.contains("\"" + KeycloakEnvironment.UNKNOWN_EXCLUDED_ENTRY + "\"")),
                warnings.toString());
    }

    @Test
    void showsAHiddenCharacterOfAnEntryAsItsCodePoint() {
        List<String> warnings = excludedRealmWarnings();

        assertTrue(warnings.stream().anyMatch(line -> line.contains("\"no-such<U+0009>realm\"")), warnings.toString());
    }

    @Test
    void doesNotWarnAboutAnExcludedRealmThatTheImportCreated() {
        List<String> warnings = excludedRealmWarnings();

        assertEquals(3, warnings.size(), warnings.toString());
        assertFalse(warnings.stream().anyMatch(line -> line.contains("\"" + KeycloakEnvironment.EXCLUDED_REALM_ID + "\"")),
                warnings.toString());
    }

    @Test
    void doesNotPrintOtherRealmIdsInTheWarning() {
        String homeAId = ADMIN.realm("home-a").toRepresentation().getId();

        List<String> warnings = excludedRealmWarnings();

        assertEquals(3, warnings.size(), warnings.toString());
        assertFalse(warnings.stream().anyMatch(line -> line.contains(homeAId)), warnings.toString());
    }

    @Test
    void runsTheRequestedVersion() {
        String running = ADMIN.serverInfo().getInfo().getSystemInfo().getVersion();
        assertEquals(KeycloakEnvironment.KEYCLOAK_VERSION, running);
    }

    private static List<String> excludedRealmWarnings() {
        return KEYCLOAK.getLogs().lines()
                .filter(line -> line.contains(" WARN ") && line.contains("excluded-realm-ids"))
                .toList();
    }
}
