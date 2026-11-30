package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.representations.idm.ComponentRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RequiredActionProviderRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.ADMIN;
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.INTERNAL_URL;
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.realmUrl;
import static net.exoego.keycloak.crossrealm.Logins.USER_STORAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExampleSetupIT {

    private static final String ENTRY = "example-entry";
    private static final String CLINIC_A = "example-clinic-a";
    private static final String CLINIC_B = "example-clinic-b";
    private static final String APP = "example-app";
    private static final String ALIAS = "entry";
    private static final String EXAMPLE_REDIRECT_URI = "http://localhost:3000/callback";
    private static final Path DIRECTORY = Path.of(System.getProperty("example.dir"));

    @BeforeAll
    static void importTheExample() throws IOException {
        for (String realm : List.of(ENTRY, CLINIC_A, CLINIC_B)) {
            ADMIN.realms().create(read(realm));
        }
    }

    @AfterAll
    static void disableTheExample() {
        for (String realm : List.of(ENTRY, CLINIC_A, CLINIC_B)) {
            RealmRepresentation rep = ADMIN.realm(realm).toRepresentation();
            rep.setEnabled(false);
            ADMIN.realm(realm).update(rep);
        }
    }

    @Test
    void aUserLogsInAtTheEntryRealmAndThenAtTheHomeRealm() throws Exception {
        try (Browser browser = new Browser()) {
            Tokens entryTokens = firstStep(browser, "mika@clinic-a", "mika-password");

            assertEquals(CLINIC_A, entryTokens.idToken().claims().get("home_realm"));
            assertEquals("Clinic A", entryTokens.idToken().claims().get("home_realm_display_name"));
            assertEquals(realmUrl(ENTRY), entryTokens.idToken().issuer());

            Tokens homeTokens = secondStep(browser, CLINIC_A);

            String userId = Logins.userId(CLINIC_A, "mika@clinic-a");
            assertEquals(userId, homeTokens.idToken().subject());
            assertEquals("mika@clinic-a", homeTokens.idToken().preferredUsername());
            assertEquals(realmUrl(CLINIC_A), homeTokens.idToken().issuer());
            String proxyId = Logins.proxyIdOf(ENTRY, CLINIC_A, "mika@clinic-a");
            assertEquals(proxyId, entryTokens.idToken().subject());
            assertEquals(0, ADMIN.realm(ENTRY).users().get(proxyId).getUserSessions().size());
            assertEquals(1, ADMIN.realm(CLINIC_A).users().get(userId).getUserSessions().size());
        }
    }

    @Test
    void anEmailAddressFindsTheHomeRealmOfTheUser() throws Exception {
        try (Browser browser = new Browser()) {
            Tokens entryTokens = firstStep(browser, "rina@clinic-b.example.org", "rina-password");

            assertEquals(CLINIC_B, entryTokens.idToken().claims().get("home_realm"));

            Tokens homeTokens = secondStep(browser, CLINIC_B);

            assertEquals(Logins.userId(CLINIC_B, "rina@clinic-b"), homeTokens.idToken().subject());
            assertEquals(realmUrl(CLINIC_B), homeTokens.idToken().issuer());
        }
    }

    @Test
    void aUserWithoutEmailLogsInThroughBothSteps() throws Exception {
        try (Browser browser = new Browser()) {
            Tokens entryTokens = firstStep(browser, "taro@clinic-a", "taro-password");

            assertEquals(CLINIC_A, entryTokens.idToken().claims().get("home_realm"));

            Tokens homeTokens = secondStep(browser, CLINIC_A);

            assertEquals(Logins.userId(CLINIC_A, "taro@clinic-a"), homeTokens.idToken().subject());
        }
    }

    @Test
    void aPasskeyLogsInAtTheEntryRealmAndThenAtTheHomeRealm() throws Exception {
        try (Browser browser = new Browser()) {
            browser.addVirtualAuthenticator();
            String userId = Logins.userId(CLINIC_B, "sota@clinic-b");
            UserRepresentation user = ADMIN.realm(CLINIC_B).users().get(userId).toRepresentation();
            user.setRequiredActions(List.of("webauthn-register-passwordless"));
            ADMIN.realm(CLINIC_B).users().get(userId).update(user);
            browser.loginAndRegisterPasskey(CLINIC_B, APP, "sota@clinic-b", "sota-password").code();
            browser.clearCookies();

            Tokens entryTokens = browser.exchangeTokens(ENTRY, APP, browser.loginWithPasskey(ENTRY, APP).code());

            assertEquals(CLINIC_B, entryTokens.idToken().claims().get("home_realm"));
            Tokens homeTokens = secondStep(browser, CLINIC_B);
            assertEquals(userId, homeTokens.idToken().subject());
        }
    }

    @Test
    void aSearchByUsernameOrEmailInTheEntryRealmFindsNobody() {
        assertEquals(List.of(), ADMIN.realm(ENTRY).users().searchByUsername("mika@clinic-a", true));
        assertEquals(List.of(), ADMIN.realm(ENTRY).users().searchByEmail("mika@clinic-a.example.org", true));
        assertEquals(List.of(), ADMIN.realm(ENTRY).users().search("mika", 0, 10));
        assertEquals(0, ADMIN.realm(ENTRY).users().count());
    }

    @Test
    void theUserStorageHasTheCachePolicyNoCache() {
        List<ComponentRepresentation> storages = ADMIN.realm(ENTRY).components()
                .query(Logins.realmId(ENTRY), USER_STORAGE);

        assertEquals(1, storages.size());
        assertEquals("cross-realm-users", storages.get(0).getProviderId());
        assertEquals("NO_CACHE", storages.get(0).getConfig().getFirst("cachePolicy"));
    }

    @Test
    void noRequiredActionOfTheEntryRealmIsOnAndVerifyProfileIsOff() {
        List<RequiredActionProviderRepresentation> actions = ADMIN.realm(ENTRY).flows().getRequiredActions();

        assertTrue(actions.stream().anyMatch(action -> "VERIFY_PROFILE".equals(action.getAlias())));
        for (RequiredActionProviderRepresentation action : actions) {
            assertFalse(action.isEnabled(), action.getAlias());
            assertFalse(action.isDefaultAction(), action.getAlias());
        }
    }

    @Test
    void theUsernameOfAHomeRealmMustHaveTheFormOfItsOrganization() {
        String name = "pattern-" + UUID.randomUUID();
        for (String username : List.of(name, name + "@clinic-b", name + "@clinic-a.example.org", "@clinic-a")) {
            assertEquals(400, create(CLINIC_A, username), username);
        }
        assertEquals(400, create(CLINIC_B, name + "@clinic-a"));

        String id = createdId(CLINIC_A, name + "@clinic-a");

        ADMIN.realm(CLINIC_A).users().get(id).remove();
    }

    @Test
    void theHomeRealmsLinkThroughTheEntryRealmWithTheFlowsOfTheExtension() {
        for (String realm : List.of(CLINIC_A, CLINIC_B)) {
            var provider = ADMIN.realm(realm).identityProviders().get(ALIAS).toRepresentation();

            assertEquals("oidc", provider.getProviderId());
            assertEquals("cross-realm-link-flow", provider.getFirstBrokerLoginFlowAlias());
            assertEquals("cross-realm-cleanup-flow", provider.getPostBrokerLoginFlowAlias());
            assertTrue(ADMIN.realm(realm).toRepresentation().isBruteForceProtected());
        }
    }

    private static Tokens firstStep(Browser browser, String identifier, String password) throws Exception {
        return browser.exchangeTokens(ENTRY, APP, browser.login(ENTRY, APP, identifier, password).code());
    }

    private static Tokens secondStep(Browser browser, String homeRealm) throws Exception {
        return browser.exchangeTokens(homeRealm, APP, browser.goThroughBroker(homeRealm, APP, ALIAS).code());
    }

    private static int create(String realm, String username) {
        try (Response response = ADMIN.realm(realm).users().create(enabledUser(username))) {
            return response.getStatus();
        }
    }

    private static String createdId(String realm, String username) {
        try (Response response = ADMIN.realm(realm).users().create(enabledUser(username))) {
            assertEquals(201, response.getStatus());
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    private static UserRepresentation enabledUser(String username) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEnabled(true);
        return user;
    }

    private static RealmRepresentation read(String realm) throws IOException {
        String json = Files.readString(DIRECTORY.resolve(realm + "-realm.json"), StandardCharsets.UTF_8)
                .replace(EXAMPLE_REDIRECT_URI, Browser.REDIRECT_URI)
                .replace(INTERNAL_URL + "/realms/" + ENTRY + "/protocol/openid-connect/auth",
                        realmUrl(ENTRY) + "/protocol/openid-connect/auth");
        for (String home : List.of(CLINIC_A, CLINIC_B)) {
            json = json.replace(INTERNAL_URL + "/realms/" + home + "/broker/", realmUrl(home) + "/broker/");
        }
        return new ObjectMapper().readValue(json, RealmRepresentation.class);
    }
}
