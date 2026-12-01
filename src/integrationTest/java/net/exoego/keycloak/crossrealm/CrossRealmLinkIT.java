package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.UserSessionRepresentation;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.KEYCLOAK;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrossRealmLinkIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String PASSWORD = "the-password";

    private static TempEntryRealm entry;

    private final String username = "link-" + UUID.randomUUID();

    @BeforeAll
    static void createEntryRealm() {
        entry = TempEntryRealm.withUserStorage();
    }

    @AfterAll
    static void closeEntryRealm() {
        entry.close();
    }

    @Test
    void aUserOfTheHomeRealmIsLinkedAndLoggedIn() throws Exception {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            IdToken token = browser.exchange(home.name(), HOME_CLIENT, result.code());
            assertEquals(userId, token.subject());
            assertEquals(username, token.preferredUsername());
            assertEquals(proxyId(entry.name(), home.id(), userId), linkedSubject(home, userId));
            assertEquals(1, home.resource().users().count());
        }
    }

    @Test
    void anotherHomeRealmWithTheSameUsernameRefusesAndCreatesNothing() {
        try (TempRealm home = new TempRealm(); TempRealm other = brokeredHome(); Browser browser = new Browser()) {
            home.addUser(username, PASSWORD, true);
            String otherId = other.addUser(username, "other-password", true);

            LoginResult result = browser.loginThroughBroker(other.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertEquals(1, other.resource().users().count());
            assertEquals(List.of(), other.resource().users().get(otherId).getFederatedIdentity());
        }
    }

    @Test
    void aSecondLoginUsesTheLinkAndADisabledUserIsRefusedAtTheEntryRealm() throws Exception {
        try (TempRealm home = brokeredHome(); Browser first = new Browser(); Browser second = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            first.exchange(home.name(), HOME_CLIENT,
                    first.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code());

            IdToken token = second.exchange(home.name(), HOME_CLIENT,
                    second.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code());

            assertEquals(userId, token.subject());
            assertEquals(1, home.resource().users().get(userId).getFederatedIdentity().size());
            home.disableUser(userId);
            try (Browser third = new Browser()) {
                Logins.assertRejected(third.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD));
            }
        }
    }

    @Test
    void aSubjectOfAnUnknownComponentIsRefusedAndCreatesNothing() {
        String homeRealmId = shortId();
        String homeUserId = shortId();
        String subject = "f:" + shortId() + ":" + homeRealmId + ":" + homeUserId;
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm plain = new TempRealm(); TempRealm home = new TempRealm(homeRealmId);
                Browser browser = new Browser()) {
            plain.setName(plain.addUser(username, PASSWORD, true), "Link", "User");
            home.importUserWithId(homeUserId, username);
            home.addPublicClient(HOME_CLIENT);
            home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
            plain.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
            plain.addHardcodedClaimMapper(clientId, "sub", subject);
            home.addOpenIdProvider(ALIAS, plain.name(), clientId, secret, FLOW);

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertEquals(List.of(), home.resource().users().get(homeUserId).getFederatedIdentity());
            assertEquals(1, home.resource().users().count());
        }
    }

    @Test
    void theEntrySessionIsRemovedAfterTheFirstAndLaterLogins() {
        try (TempRealm home = brokeredHomeWithCleanup("broker-" + UUID.randomUUID(), 1); Browser first = new Browser(); Browser second = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");

            first.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            String proxy = linkedSubject(home, userId);
            assertEquals(0, entry.resource().users().get(proxy).getUserSessions().size());
            assertEquals(1, home.resource().users().get(userId).getUserSessions().size());

            second.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            assertEquals(0, entry.resource().users().get(proxy).getUserSessions().size());
            assertEquals(2, home.resource().users().get(userId).getUserSessions().size());
        }
    }

    @Test
    void anotherEntrySessionOfTheSameUserStays() throws Exception {
        try (TempRealm home = brokeredHomeWithCleanup("broker-" + UUID.randomUUID(), 1); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            Logins.logIn(entry.name(), username, PASSWORD);
            String earlier = entry.resource().users().get(proxyId(entry.name(), home.id(), userId))
                    .getUserSessions().get(0).getId();

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            assertEquals(List.of(earlier), entry.resource().users().get(linkedSubject(home, userId))
                    .getUserSessions().stream().map(UserSessionRepresentation::getId).toList());
        }
    }

    @Test
    void theOfflineEntrySessionIsRemovedToo() {
        String brokerClientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = brokeredHomeWithCleanup(brokerClientId, 1); Browser browser = new Browser()) {
            home.setIdentityProviderScope(ALIAS, "openid offline_access");
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            String brokerClient = entry.resource().clients().findByClientId(brokerClientId).get(0).getId();
            String proxy = linkedSubject(home, userId);
            assertEquals(0, entry.resource().users().get(proxy).getUserSessions().size());
            assertEquals(0, entry.resource().users().get(proxy).getOfflineSessions(brokerClient).size());
        }
    }

    @Test
    void theLoginGoesOnWhenTheEntrySessionIsAlreadyGone() {
        try (TempRealm home = brokeredHomeWithCleanup("broker-" + UUID.randomUUID(), 2); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            assertEquals(0, entry.resource().users().get(linkedSubject(home, userId)).getUserSessions().size());
            assertEquals(1, home.resource().users().get(userId).getUserSessions().size());
        }
    }

    @Test
    void theEntrySessionOfAnotherUserStays() {
        String brokerClientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = brokeredHomeWithCleanup(brokerClientId, 1); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            String otherId = home.addUser(username + "-other", PASSWORD, true);
            home.setName(otherId, "Other", "User");
            String otherProxy = proxyId(entry.name(), home.id(), otherId);
            entry.addHardcodedClaimMapper(brokerClientId, "sub", otherProxy);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

            assertEquals(1, entry.resource().users().get(proxyId(entry.name(), home.id(), userId))
                    .getUserSessions().size());
            assertEquals(1, home.resource().users().get(otherId).getUserSessions().size());
        }
    }

    @Test
    void aSubjectOfAnotherHomeRealmIsRefusedAndItsEntrySessionStays() throws Exception {
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm plain = new TempRealm(); TempRealm home = new TempRealm(); TempRealm other = new TempRealm();
                Browser browser = new Browser()) {
            String otherName = username + "-other";
            String otherId = other.addUser(otherName, PASSWORD, true);
            other.setName(otherId, "Other", "User");
            String otherProxy = proxyId(entry.name(), other.id(), otherId);
            Logins.logIn(entry.name(), otherName, PASSWORD);
            String otherSession = entry.resource().users().get(otherProxy).getUserSessions().get(0).getId();
            plain.setName(plain.addUser(username, PASSWORD, true), "Link", "User");
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            home.addPublicClient(HOME_CLIENT);
            home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
            home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
            plain.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
            plain.addHardcodedClaimMapper(clientId, "sub", otherProxy);
            plain.addHardcodedClaimMapper(clientId, "sid", otherSession);
            home.addOpenIdProvider(ALIAS, plain.name(), clientId, secret, FLOW);
            home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
            home.addFederatedIdentity(userId, ALIAS, otherProxy);

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertFalse(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            Await.staysTrue("no session of the home user",
                    () -> home.resource().users().get(userId).getUserSessions().isEmpty());
            assertEquals(1, entry.resource().users().get(otherProxy).getUserSessions().size());
            assertTrue(KEYCLOAK.getLogs().lines().anyMatch(line -> line.contains(" ERROR ")
                    && line.contains("The identity " + otherProxy + " of the identity provider " + ALIAS
                            + " does not name the user " + userId + " of the realm " + home.name() + ".")));
        }
    }

    @Test
    void aSubjectThatIsNotOursLeavesTheLoginAlone() {
        for (String subject : List.of("a-social-subject", "f:" + shortId() + ":" + shortId() + ":" + shortId())) {
            String secret = UUID.randomUUID().toString();
            String clientId = "broker-" + UUID.randomUUID();
            try (TempRealm plain = new TempRealm(); TempRealm home = new TempRealm(); Browser browser = new Browser()) {
                String plainId = plain.addUser(username, PASSWORD, true);
                plain.setName(plainId, "Link", "User");
                String userId = home.addUser(username, PASSWORD, true);
                home.setName(userId, "Link", "User");
                home.addPublicClient(HOME_CLIENT);
                home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
                home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
                plain.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
                plain.addHardcodedClaimMapper(clientId, "sub", subject);
                home.addOpenIdProvider(ALIAS, plain.name(), clientId, secret, FLOW);
                home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
                home.addFederatedIdentity(userId, ALIAS, subject);

                browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD).code();

                assertEquals(1, home.resource().users().get(userId).getUserSessions().size());
                assertEquals(1, plain.resource().users().get(plainId).getUserSessions().size());
            }
        }
    }

    @Test
    void aProviderWithoutSessionIdStopsTheLoginWithAClearLogMessage() {
        String brokerClientId = "broker-" + UUID.randomUUID();
        try (TempEntryRealm oauthEntry = TempEntryRealm.withUserStorage(); TempRealm home = new TempRealm();
                Browser browser = new Browser()) {
            oauthEntry.setFrontendUrl(KEYCLOAK.getAuthServerUrl());
            String secret = UUID.randomUUID().toString();
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            home.enableEvents();
            home.addPublicClient(HOME_CLIENT);
            home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
            home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
            oauthEntry.addConfidentialClient(brokerClientId, secret, List.of(home.brokerEndpoint(ALIAS)));
            home.addOAuth2Provider(ALIAS, oauthEntry.name(), brokerClientId, secret, FLOW);
            home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
            home.addFederatedIdentity(userId, ALIAS, proxyId(oauthEntry.name(), home.id(), userId));

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertEquals(0, home.resource().users().get(userId).getUserSessions().size());
            assertTrue(KEYCLOAK.getLogs().lines().anyMatch(line -> line.contains(" ERROR ")
                    && line.contains("The identity provider " + ALIAS + " of the realm " + home.name()
                            + " is not of type OpenID Connect. Use an OpenID Connect identity provider for the entry realm.")));
            Await.until("a failed post login event of the user", () -> !home.resource().getEvents(
                    List.of("IDENTITY_PROVIDER_POST_LOGIN_ERROR"), null, userId, null, null, null, null, null).isEmpty());
        }
    }

    @Test
    void anIssuerThatIsNotTheEntryRealmCannotLogInAsAHomeUser() throws Exception {
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            String subject = proxyId(entry.name(), home.id(), userId);
            try (FakeIssuer issuer = new FakeIssuer(KeycloakEnvironment.FAKE_ISSUER_PORT, clientId, subject)) {
                home.addPublicClient(HOME_CLIENT);
                home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
                home.addOpenIdProviderWithoutSignature(ALIAS, issuer.authorizationUrl(), issuer.tokenUrl(), clientId,
                        FLOW);

                LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

                assertTrue(result.error().contains("Unexpected error"), result.error());
                assertEquals(List.of(), home.resource().users().get(userId).getFederatedIdentity());
                assertEquals(0, home.resource().users().get(userId).getUserSessions().size());
                assertTrue(KEYCLOAK.getLogs().lines().anyMatch(line -> line.contains(" ERROR ")
                        && line.contains("The identity provider " + ALIAS + " of the realm " + home.name()
                                + " is not the entry realm of the identity " + subject + ".")));
            }
        }
    }

    @Test
    void anIssuerThatIsNotTheEntryRealmStopsThePostLogin() throws Exception {
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            String subject = proxyId(entry.name(), home.id(), userId);
            try (FakeIssuer issuer = new FakeIssuer(KeycloakEnvironment.FAKE_ISSUER_PORT, clientId, subject)) {
                home.enableEvents();
                home.addPublicClient(HOME_CLIENT);
                home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
                home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
                home.addOpenIdProviderWithoutSignature(ALIAS, issuer.authorizationUrl(), issuer.tokenUrl(), clientId,
                        FLOW);
                home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
                home.addFederatedIdentity(userId, ALIAS, subject);

                LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

                assertTrue(result.error().contains("Unexpected error"), result.error());
                assertEquals(0, home.resource().users().get(userId).getUserSessions().size());
                assertTrue(KEYCLOAK.getLogs().lines().anyMatch(line -> line.contains(" ERROR ")
                        && line.contains("The identity provider " + ALIAS + " of the realm " + home.name()
                                + " is not the entry realm. Use the entry realm as the identity provider.")));
                Await.until("a failed post login event of the user", () -> home.resource().getEvents(
                        List.of("IDENTITY_PROVIDER_POST_LOGIN_ERROR"), null, userId, null, null, null, null, null)
                        .stream().anyMatch(event -> "identity_provider_login_failure".equals(event.getError())));
            }
        }
    }

    @Test
    void theClientGoesOnToTheHomeRealmWithNoPage() throws Exception {
        try (TempRealm home = brokeredHomeWithCleanup("broker-" + UUID.randomUUID(), 1); Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            entry.addUserAttributeMapper(Logins.CLIENT, "home_realm", "home_realm");

            LoginResult entryLogin = browser.login(entry.name(), Logins.CLIENT, username, PASSWORD);
            IdToken entryToken = browser.exchange(entry.name(), Logins.CLIENT, entryLogin.code());
            assertEquals(home.name(), entryToken.claims().get("home_realm"));
            String proxy = proxyId(entry.name(), home.id(), userId);
            assertEquals(1, entry.resource().users().get(proxy).getUserSessions().size());

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertFalse(result.isLoginForm());
            assertTrue(browser.url().startsWith(Browser.REDIRECT_URI), browser.url());
            IdToken token = browser.exchange(home.name(), HOME_CLIENT, result.code());
            assertEquals(userId, token.subject());
            assertEquals(0, entry.resource().users().get(proxy).getUserSessions().size());
            assertEquals(1, home.resource().users().get(userId).getUserSessions().size());
        }
    }

    @Test
    void aLockedOutUserIsNotLinkedAtTheFirstLogin() {
        try (TempRealm home = brokeredHome(); Browser browser = new Browser(); Browser attacker = new Browser()) {
            home.protectFromBruteForce(2);
            home.enableEvents();
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Link", "User");
            browser.login(entry.name(), Logins.CLIENT, username, PASSWORD).code();
            Logins.assertRejected(attacker.login(entry.name(), Logins.CLIENT, username, "not-the-password"));
            Logins.assertRejected(attacker.login(entry.name(), Logins.CLIENT, username, "not-the-password"));
            Await.until("a lockout", () -> home.isLockedOut(userId));

            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertEquals(List.of(), home.resource().users().get(userId).getFederatedIdentity());
            Await.until("a lockout error of the user at the first login", () -> home.resource().getEvents(
                    List.of("IDENTITY_PROVIDER_FIRST_LOGIN_ERROR"), null, userId, null, null, null, null, null).stream()
                    .anyMatch(event -> "user_temporarily_disabled".equals(event.getError())));
            Await.staysTrue("still locked out", () -> home.isLockedOut(userId));
        }
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String linkedSubject(TempRealm home, String userId) {
        var links = home.resource().users().get(userId).getFederatedIdentity();
        assertEquals(1, links.size());
        assertEquals(ALIAS, links.get(0).getIdentityProvider());
        return links.get(0).getUserId();
    }

    private static TempRealm brokeredHomeWithCleanup(String brokerClientId, int times) {
        TempRealm home = new TempRealm();
        String secret = UUID.randomUUID().toString();
        home.addPublicClient(HOME_CLIENT);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", times);
        entry.addConfidentialClient(brokerClientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), brokerClientId, secret, FLOW);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
        return home;
    }

    private static TempRealm brokeredHome() {
        TempRealm home = new TempRealm();
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        home.addPublicClient(HOME_CLIENT);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        return home;
    }
}
