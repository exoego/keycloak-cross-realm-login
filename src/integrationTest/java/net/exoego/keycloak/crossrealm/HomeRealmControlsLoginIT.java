package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.Logins.CLIENT;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeRealmControlsLoginIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String PASSWORD = "the-password";
    private static final String WRONG = "not-the-password";
    private static final String NEW_PASSWORD = "the-new-password";
    private static final String PASSKEY_ERROR = "Passkey authentication result is invalid.";

    private static final Set<String> TIMING = Set.of("iat", "exp", "auth_time");

    private static TempEntryRealm entry;

    private final String username = "ctl-" + UUID.randomUUID();

    @BeforeAll
    static void createEntryRealm() {
        entry = TempEntryRealm.withUserStorage();
    }

    @AfterAll
    static void closeEntryRealm() {
        entry.close();
    }

    @Test
    void aUserDisabledBetweenTheStepsIsRefusedAtTheFirstBrokerLogin() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            browser.login(entry.name(), CLIENT, username, PASSWORD).code();
            home.disableUser(userId);

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertRefused(browser, result);
            assertNoLoginAtHome(home, userId, 0);
        }
    }

    @Test
    void aUserDisabledBetweenTheStepsIsRefusedAtALaterLogin() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();
            browser.clearCookies();
            browser.login(entry.name(), CLIENT, username, PASSWORD).code();
            home.disableUser(userId);

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertRefused(browser, result);
            assertNoLoginAtHome(home, userId, 1);
        }
    }

    @Test
    void aRequiredActionOfTheHomeUserIsDoneInTheHomeRealmBeforeTheClientGetsACode() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            home.requireAction(userId, "UPDATE_PASSWORD");

            browser.loginThroughBrokerToPasswordUpdate(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(browser.isPasswordUpdatePage());
            assertTrue(browser.url().startsWith(KeycloakEnvironment.realmUrl(home.name())), browser.url());
            assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            String code = browser.updatePassword(NEW_PASSWORD).code();
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, code).subject());
            assertEquals(List.of(), home.resource().users().get(userId).toRepresentation().getRequiredActions());
        }
    }

    @Test
    void aDirectLoginAfterThePasswordExpiredAsksForANewPassword() throws Exception {
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            home.addPublicClient(HOME_CLIENT);
            String userId = addUser(home);
            expirePassword(home, userId);

            browser.loginToPasswordUpdate(home.name(), HOME_CLIENT, username, PASSWORD);

            assertTrue(browser.isPasswordUpdatePage());
            String code = browser.updatePassword(NEW_PASSWORD).code();
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, code).subject());
        }
    }

    @Test
    void aLoginThroughTheEntryRealmAfterThePasswordExpiredAsksForANewPassword() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            expirePassword(home, userId);

            browser.loginThroughBrokerToPasswordUpdate(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(browser.isPasswordUpdatePage(), browser.url());
        }
    }

    @Test
    void aLaterLoginThroughTheEntryRealmAfterThePasswordExpiredAsksForANewPassword() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();
            browser.clearCookies();
            expirePassword(home, userId);

            browser.loginThroughBrokerToPasswordUpdate(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(browser.isPasswordUpdatePage(), browser.url());
        }
    }

    @Test
    void aHomeRealmDisabledBetweenTheStepsFailsTheSecondStep() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            browser.login(entry.name(), CLIENT, username, PASSWORD).code();
            home.disable();

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertRefused(browser, result);
            assertNoLoginAtHome(home, userId, 0);
        }
    }

    @Test
    void aUserLockedOutBetweenTheStepsIsRefusedAtALaterLogin() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser(); Browser attacker = new Browser()) {
            home.protectFromBruteForce(2);
            String userId = addUser(home);
            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();
            browser.clearCookies();
            browser.login(entry.name(), CLIENT, username, PASSWORD).code();
            Logins.assertRejected(attacker.login(entry.name(), CLIENT, username, WRONG));
            Logins.assertRejected(attacker.login(entry.name(), CLIENT, username, WRONG));
            Await.until("a lockout", () -> home.isLockedOut(userId));

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertRefused(browser, result);
            assertNoLoginAtHome(home, userId, 1);
        }
    }

    @Test
    void theTokensOfTheHomeRealmAreTheSameAsAfterADirectLoginApartFromTheSessionClaims() throws Exception {
        try (TempRealm home = brokeredHome(); Browser direct = new Browser(); Browser brokered = new Browser()) {
            String userId = addUser(home);
            home.giveRealmRole(userId, "home-only-role");
            home.addToGroup(userId, "home-only-group");
            home.addGroupMembershipMapper(HOME_CLIENT, "groups");

            Tokens fromDirect = direct.exchangeTokens(home.name(), HOME_CLIENT,
                    direct.login(home.name(), HOME_CLIENT, username, PASSWORD).code());
            Tokens fromEntry = brokered.exchangeTokens(home.name(), HOME_CLIENT,
                    brokered.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code());

            assertEquals(userId, fromEntry.idToken().subject());
            assertEquals(List.of("home-only-group"), fromEntry.idToken().claims().get("groups"));
            assertTrue(fromEntry.accessToken().claims().toString().contains("home-only-role"));
            assertEquals(Set.of("at_hash", "jti", "sid"), differences(fromDirect.idToken(), fromEntry.idToken()));
            assertEquals(Set.of("jti", "sid"), differences(fromDirect.accessToken(), fromEntry.accessToken()));
        }
    }

    @Test
    void aPasskeyOfAHomeRealmThatOffersNoPasskeysIsRefusedAndRecordedWithoutCountingIt() {
        try (TempEntryRealm ownEntry = TempEntryRealm.withUserStorage(); TempRealm home = new TempRealm();
                Browser browser = new Browser()) {
            home.protectFromBruteForce(2);
            home.enableEvents();
            ownEntry.allowPasskeys();
            browser.addVirtualAuthenticator();
            String userId = Logins.registerPasskey(home, browser, username, PASSWORD);
            home.forbidPasskeys();

            LoginResult result = browser.loginWithPasskey(ownEntry.name(), CLIENT);

            assertPasskeyRefused(result);
            Await.until("a failed login event", () -> home.loginErrors(userId).size() == 1);
            assertEquals("invalid_user_credentials", home.loginErrors(userId).get(0).getError());
            Await.staysTrue("no failure counted", () -> home.numFailures(userId) == 0);
        }
    }

    @Test
    void aPasskeyOfAHomeRealmWithThePasswordlessStepInItsBrowserFlowLogsInAtTheEntryRealm() {
        passkeyLogin("REQUIRED", null).code();
    }

    @Test
    void aPasskeyOfAHomeRealmWithThePasswordlessStepInASubflowLogsInAtTheEntryRealm() {
        passkeyLogin("REQUIRED", "REQUIRED").code();
    }

    @Test
    void aPasskeyOfAHomeRealmWithADisabledPasswordlessStepIsRefused() {
        assertPasskeyRefused(passkeyLogin("DISABLED", null));
    }

    @Test
    void aPasskeyOfAHomeRealmWithThePasswordlessStepInADisabledSubflowIsRefused() {
        assertPasskeyRefused(passkeyLogin("REQUIRED", "DISABLED"));
    }

    @Test
    void aPasskeyIsRefusedWhenOnlyABrowserFlowOverrideOfAClientHasThePasswordlessStep() {
        try (TempEntryRealm ownEntry = TempEntryRealm.withUserStorage(); TempRealm home = new TempRealm();
                Browser browser = new Browser()) {
            ownEntry.allowPasskeys();
            browser.addVirtualAuthenticator();
            Logins.registerPasskey(home, browser, username, PASSWORD);
            home.forbidPasskeys();
            home.overrideBrowserFlowWithPasswordlessStep(HOME_CLIENT, "REQUIRED", null);

            assertPasskeyRefused(browser.loginWithPasskey(ownEntry.name(), CLIENT));
        }
    }

    @Test
    void aPasskeyLoginThroughTheEntryRealmAsksForNoNewPasswordAfterThePasswordExpired() throws Exception {
        try (TempEntryRealm ownEntry = TempEntryRealm.withUserStorage(); TempRealm home = new TempRealm();
                Browser browser = new Browser()) {
            ownEntry.allowPasskeys();
            browser.addVirtualAuthenticator();
            String userId = Logins.registerPasskey(home, browser, username, PASSWORD);
            link(home, ownEntry);
            expirePassword(home, userId);

            LoginResult direct = browser.loginWithPasskey(home.name(), HOME_CLIENT);
            assertFalse(browser.isPasswordUpdatePage());
            direct.code();
            browser.clearCookies();
            LoginResult brokered = browser.loginWithPasskeyThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertFalse(browser.isPasswordUpdatePage());
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, brokered.code()).subject());
        }
    }

    private LoginResult passkeyLogin(String stepRequirement, String subflowRequirement) {
        try (TempEntryRealm ownEntry = TempEntryRealm.withUserStorage(); TempRealm home = new TempRealm();
                Browser browser = new Browser()) {
            ownEntry.allowPasskeys();
            browser.addVirtualAuthenticator();
            Logins.registerPasskey(home, browser, username, PASSWORD);
            home.forbidPasskeys();
            home.useBrowserFlowWithPasswordlessStep(stepRequirement, subflowRequirement);
            return browser.loginWithPasskey(ownEntry.name(), CLIENT);
        }
    }

    private static void assertPasskeyRefused(LoginResult result) {
        assertTrue(result.isLoginForm());
        assertEquals(PASSKEY_ERROR, result.error());
    }

    @Test
    void aUserCannotLinkTheIdentityOfAnotherHomeRealmFromTheAccountAndLogInWithIt() {
        try (TempRealm x = brokeredHome(); TempRealm y = new TempRealm(); Browser owner = new Browser();
                Browser other = new Browser()) {
            String linkedId = addUser(x);
            String otherName = username + "-other";
            String otherId = y.addUser(otherName, "other-password", true);
            y.setName(otherId, "Other", "User");
            owner.login(x.name(), HOME_CLIENT, username, PASSWORD).code();

            owner.linkIdentityProvider(x.name(), HOME_CLIENT, ALIAS, otherName, "other-password");
            assertEquals(List.of(proxyId(entry.name(), y.id(), otherId)), x.resource().users().get(linkedId)
                    .getFederatedIdentity().stream().map(link -> link.getUserId()).toList());
            other.login(entry.name(), CLIENT, otherName, "other-password").code();
            LoginResult result = other.goThroughBroker(x.name(), HOME_CLIENT, ALIAS);

            assertRefused(other, result);
            assertNoLoginAtHome(x, linkedId, 1);
        }
    }

    @Test
    void aLinkToAnotherUserOfTheSameHomeRealmDoesNotLogInTheLinkedUser() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String linkedId = addUser(home);
            String otherName = username + "-other";
            String otherId = home.addUser(otherName, PASSWORD, true);
            home.setName(otherId, "Other", "User");
            home.addFederatedIdentity(linkedId, ALIAS, proxyId(entry.name(), home.id(), otherId));
            browser.login(entry.name(), CLIENT, otherName, PASSWORD).code();

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertRefused(browser, result);
            assertNoLoginAtHome(home, linkedId, 0);
            assertNoLoginAtHome(home, otherId, 0);
        }
    }

    @Test
    void anAdministratorOfTheEntryRealmLogsInAsAHomeUserWithNoPasswordAndNoChangeOfAFlow() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = addUser(home);
            entry.addUserAttributeMapper(CLIENT, "home_realm", "home_realm");

            browser.impersonate(entry.name(), proxyId(entry.name(), home.id(), userId));
            IdToken entryToken = browser.exchange(entry.name(), CLIENT, browser.visit(entry.name(), CLIENT).code());
            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertEquals(home.name(), entryToken.claims().get("home_realm"));
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, result.code()).subject());
        }
    }

    private String addUser(TempRealm home) {
        String userId = home.addUser(username, PASSWORD, true);
        home.setName(userId, "Home", "User");
        return userId;
    }

    private static void expirePassword(TempRealm home, String userId) {
        long created = home.resource().users().get(userId).credentials().get(0).getCreatedDate();
        Await.until("a password older than one second", () -> System.currentTimeMillis() - created > 3000);
        home.setPasswordPolicy("forceExpiredPasswordChange(0)");
    }

    private static void assertRefused(Browser browser, LoginResult result) {
        assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
        assertFalse(result.isChooser());
    }

    private static void assertNoLoginAtHome(TempRealm home, String userId, int sessionsBefore) {
        Await.staysTrue("no new session of the home user",
                () -> home.resource().users().get(userId).getUserSessions().size() == sessionsBefore);
    }

    private static Set<String> differences(IdToken one, IdToken other) {
        Set<String> keys = new TreeSet<>(one.claims().keySet());
        keys.addAll(other.claims().keySet());
        Map<String, Object> a = one.claims();
        Map<String, Object> b = other.claims();
        for (String key : TIMING) {
            assertTrue(a.containsKey(key) && b.containsKey(key), key);
        }
        keys.removeAll(TIMING);
        keys.removeIf(key -> Objects.equals(a.get(key), b.get(key)));
        return keys;
    }

    private static TempRealm brokeredHome() {
        TempRealm home = new TempRealm();
        home.addPublicClient(HOME_CLIENT);
        link(home, entry);
        return home;
    }

    private static void link(TempRealm home, TempEntryRealm entry) {
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
    }
}
