package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.Logins.CLIENT;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComingBackIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String SECOND_CLIENT = "second-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String PASSWORD = "the-password";

    private static TempEntryRealm entry;

    private final String username = "back-" + UUID.randomUUID();

    @BeforeAll
    static void createEntryRealm() {
        entry = TempEntryRealm.withUserStorage();
        entry.addUserAttributeMapper(CLIENT, "home_realm", "home_realm");
    }

    @AfterAll
    static void closeEntryRealm() {
        entry.close();
    }

    @Test
    void aSecondClientOfTheHomeRealmGetsACodeForTheSameUserWithNoPage() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Coming", "Back");
            home.addPublicClient(SECOND_CLIENT);
            loginThroughEntryRealm(home, browser);

            LoginResult result = browser.askWithoutPage(home.name(), SECOND_CLIENT);

            assertTrue(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            assertFalse(result.isLoginForm());
            assertEquals(userId, browser.exchange(home.name(), SECOND_CLIENT, result.code()).subject());
        }
    }

    @Test
    void aClientAtTheEntryRealmSeesTheLoginFormBecauseTheEntrySessionIsGone() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Coming", "Back");
            loginThroughEntryRealm(home, browser);

            LoginResult result = browser.visit(entry.name(), CLIENT);

            assertTrue(result.isLoginForm());
            assertEquals(1, home.resource().users().get(userId).getUserSessions().size());
        }
    }

    @Test
    void withNoSessionAtTheHomeRealmThePromptNoneRequestGetsLoginRequiredAtTheRedirectUri() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            LoginResult result = browser.askWithoutPage(home.name(), HOME_CLIENT);

            assertTrue(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            assertNull(browser.evaluate("new URL(location.href).searchParams.get('code')"));
            assertEquals("login_required", result.error());
        }
    }

    @Test
    void theHintOfTheIdentityProviderChangesNothingWithNoSessionAtTheHomeRealm() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            LoginResult result = browser.askWithoutPageThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertTrue(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            assertEquals("login_required", result.error());
        }
    }

    @Test
    void aNameThatIsNoRealmEndsOnAnErrorPageOfKeycloak() {
        try (Browser browser = new Browser()) {
            LoginResult result = browser.askWithoutPage("no-realm-" + UUID.randomUUID(), HOME_CLIENT);

            assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            assertEquals("Page not found", result.error());
        }
    }

    @Test
    void aRealmThatDoesNotKnowTheClientEndsOnAnErrorPageOfKeycloak() {
        try (TempRealm other = new TempRealm(); Browser browser = new Browser()) {
            LoginResult result = browser.askWithoutPage(other.name(), HOME_CLIENT);

            assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            assertEquals("Client not found.", result.error());
        }
    }

    @Test
    void aPlainRequestWithTheHintShowsTheEntryLoginPageAndAUserOfAnotherHomeRealmEndsOnAnErrorPage() {
        try (TempRealm home = brokeredHome(); TempRealm other = new TempRealm(); Browser browser = new Browser()) {
            other.addUser(username, PASSWORD, true);

            LoginResult shown = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);
            assertTrue(shown.isLoginForm());
            assertTrue(browser.url().startsWith(KeycloakEnvironment.realmUrl(entry.name())), browser.url());

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertTrue(browser.url().startsWith(KeycloakEnvironment.realmUrl(home.name())), browser.url());
        }
    }

    @Test
    void afterALogoutAtTheHomeRealmNoRealmHasASessionOfTheUser() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Coming", "Back");
            home.addPublicClient(SECOND_CLIENT);
            String code = loginThroughEntryRealm(home, browser);
            String idToken = browser.exchangeTokens(home.name(), HOME_CLIENT, code).rawIdToken();
            String proxy = proxyId(entry.name(), home.id(), userId);
            assertEquals(1, home.resource().users().get(userId).getUserSessions().size());

            browser.logout(home.name(), idToken);

            assertEquals(0, home.resource().users().get(userId).getUserSessions().size());
            assertEquals(0, entry.resource().users().get(proxy).getUserSessions().size());
            assertEquals("login_required", browser.askWithoutPage(home.name(), SECOND_CLIENT).error());
            assertTrue(browser.visit(entry.name(), CLIENT).isLoginForm());
        }
    }

    private String loginThroughEntryRealm(TempRealm home, Browser browser) throws Exception {
        LoginResult entryLogin = browser.login(entry.name(), CLIENT, username, PASSWORD);
        IdToken entryToken = browser.exchange(entry.name(), CLIENT, entryLogin.code());
        assertEquals(home.name(), entryToken.claims().get("home_realm"));
        LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);
        assertTrue(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
        return result.code();
    }

    private static TempRealm brokeredHome() {
        TempRealm home = new TempRealm();
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        home.addPublicClient(HOME_CLIENT);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
        return home;
    }
}
