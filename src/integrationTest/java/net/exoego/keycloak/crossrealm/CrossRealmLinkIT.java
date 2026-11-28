package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrossRealmLinkIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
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

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String linkedSubject(TempRealm home, String userId) {
        var links = home.resource().users().get(userId).getFederatedIdentity();
        assertEquals(1, links.size());
        assertEquals(ALIAS, links.get(0).getIdentityProvider());
        return links.get(0).getUserId();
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
