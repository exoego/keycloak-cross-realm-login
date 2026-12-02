package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.KEYCLOAK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissingSecondFactorIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String PASSWORD = "the-password";

    private final String username = "missing-" + UUID.randomUUID();

    @Test
    void aPostLoginFlowWithoutTheSecondFactorStopsTheLoginWhenTheBrowserFlowHasOne() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Missing", "Factor");

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            Await.staysTrue("no session of the home user",
                    () -> home.resource().users().get(userId).getUserSessions().isEmpty());
            assertTrue(KEYCLOAK.getLogs().lines().anyMatch(line -> line.contains(" ERROR ")
                    && line.contains("The browser flow of the realm " + home.name()
                            + " has a second factor step, but the post login flow of the identity provider " + ALIAS
                            + " has none. Add the second factor to the post login flow, "
                            + "or turn the check off in the step Cross Realm Session Cleanup.")));
        }
    }

    @Test
    void theSwitchOnTheStepTurnsTheCheckOff() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Missing", "Factor");
            home.turnOffSecondFactorCheck(POST_FLOW);

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, result.code()).subject());
        }
    }

    @Test
    void aBrowserFlowWithTheSecondFactorStepDisabledNeedsNoSecondFactorInThePostLoginFlow() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Missing", "Factor");
            home.disableBrowserFlowStep("OTP Form");

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, result.code()).subject());
        }
    }

    @Test
    void aBrowserFlowWithTheSubflowOfTheSecondFactorDisabledNeedsNoSecondFactorInThePostLoginFlow() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry);
                Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Missing", "Factor");
            home.disableBrowserFlowStep("Browser - Conditional 2FA");

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, result.code()).subject());
        }
    }

    private static TempRealm brokeredHome(TempEntryRealm entry) {
        TempRealm home = new TempRealm();
        String clientId = "broker-" + UUID.randomUUID();
        String secret = UUID.randomUUID().toString();
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        home.addPostBrokerLoginFlowWithoutOtp(POST_FLOW, "cross-realm-session-cleanup", 1);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
        home.addPublicClient(HOME_CLIENT);
        return home;
    }
}
