package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.Logins.CLIENT;
import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeRealmFailureResetIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String PASSWORD = "the-password";
    private static final String WRONG = "not-the-password";

    private final String username = "reset-" + UUID.randomUUID();

    @Test
    void aPasswordLoginThroughTheEntryRealmResetsTheFailuresAtTheFirstAndLaterLogins() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            home.addPublicClient(HOME_CLIENT);
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Reset", "User");
            failOnce(entry, home, browser, userId);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            Await.until("no failure after the first login", () -> home.numFailures(userId) == 0);
            browser.clearCookies();
            failOnce(entry, home, browser, userId);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            Await.until("no failure after a later login", () -> home.numFailures(userId) == 0);
        }
    }

    @Test
    void aPasswordLoginWithoutAPostLoginFlowResetsTheFailuresAtTheFirstLogin() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage();
                TempRealm home = brokeredHomeWithoutPostLoginFlow(entry, "broker-" + UUID.randomUUID());
                Browser browser = new Browser()) {
            home.addPublicClient(HOME_CLIENT);
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Reset", "User");
            failOnce(entry, home, browser, userId);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            Await.until("no failure after the first login", () -> home.numFailures(userId) == 0);
        }
    }

    @Test
    void aPasswordLoginWithOfflineAccessResetsTheFailures() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            home.setIdentityProviderScope(ALIAS, "openid offline_access");
            home.addPublicClient(HOME_CLIENT);
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Reset", "User");
            failOnce(entry, home, browser, userId);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            Await.until("no failure after the login", () -> home.numFailures(userId) == 0);
        }
    }

    @Test
    void aPasswordLoginThroughTheChooserResetsTheFailuresOfTheChosenUserOnly() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                TempRealm other = new TempRealm(); Browser browser = new Browser()) {
            home.setDisplayName("Alpha");
            other.setDisplayName("Bravo");
            other.protectFromBruteForce(5);
            home.addPublicClient(HOME_CLIENT);
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Reset", "User");
            String otherId = other.addUser(username, PASSWORD, true);
            failOnce(entry, home, browser, userId);
            Await.until("one failure in the other realm", () -> other.numFailures(otherId) == 1);

            assertTrue(browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).isChooser());
            browser.choose(0).code();

            Await.until("no failure in the chosen realm", () -> home.numFailures(userId) == 0);
            Await.staysTrue("one failure in the other realm", () -> other.numFailures(otherId) == 1);
        }
    }

    @Test
    void aPasskeyLoginThroughTheEntryRealmKeepsTheFailuresAtTheFirstAndLaterLogins() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            entry.allowPasskeys();
            browser.addVirtualAuthenticator();
            String userId = Logins.registerPasskey(home, browser, username, PASSWORD);
            failOnce(entry, home, browser, userId);

            browser.loginWithPasskeyThroughBroker(home.name(), HOME_CLIENT, ALIAS).code();
            browser.clearCookies();
            browser.loginWithPasskeyThroughBroker(home.name(), HOME_CLIENT, ALIAS).code();

            Await.staysTrue("one failure", () -> home.numFailures(userId) == 1);
        }
    }

    @Test
    void anEntrySessionWithoutTheNoteResetsNothing() {
        String brokerClientId = "broker-" + UUID.randomUUID();
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, brokerClientId);
                Browser browser = new Browser()) {
            home.addPublicClient(HOME_CLIENT);
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Reset", "User");
            String proxy = proxyId(entry.name(), home.id(), userId);
            entry.resource().users().get(proxy).impersonate();
            String sessionId = entry.resource().users().get(proxy).getUserSessions().get(0).getId();
            entry.addHardcodedClaimMapper(brokerClientId, "sub", proxy);
            entry.addHardcodedClaimMapper(brokerClientId, "sid", sessionId);
            failOnce(entry, home, browser, userId);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            Await.staysTrue("one failure", () -> home.numFailures(userId) == 1);
        }
    }

    private void failOnce(TempEntryRealm entry, TempRealm home, Browser browser, String userId) {
        assertRejected(browser.login(entry.name(), CLIENT, username, WRONG));
        Await.until("one failure", () -> home.numFailures(userId) == 1);
    }

    private static TempRealm brokeredHome(TempEntryRealm entry) {
        return brokeredHome(entry, "broker-" + UUID.randomUUID());
    }

    private static TempRealm brokeredHome(TempEntryRealm entry, String clientId) {
        TempRealm home = brokeredHomeWithoutPostLoginFlow(entry, clientId);
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
        return home;
    }

    private static TempRealm brokeredHomeWithoutPostLoginFlow(TempEntryRealm entry, String clientId) {
        TempRealm home = new TempRealm();
        String secret = UUID.randomUUID().toString();
        home.protectFromBruteForce(5);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        return home;
    }
}
