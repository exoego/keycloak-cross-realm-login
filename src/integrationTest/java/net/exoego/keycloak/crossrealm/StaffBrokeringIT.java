package net.exoego.keycloak.crossrealm;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.ADMIN;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class StaffBrokeringIT {

    private static final String STAFF_REALM = "home-excluded";
    private static final String ENTRY_ALIAS = "entry";
    private static final String STAFF_ALIAS = "staff";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String STANDARD_FLOW = "first broker login";
    private static final String PASSWORD = "the-password";

    private static TempEntryRealm entry;

    private final String username = "staff-" + UUID.randomUUID();

    @BeforeAll
    static void createEntryRealm() {
        entry = TempEntryRealm.withUserStorage();
    }

    @AfterAll
    static void closeEntryRealm() {
        entry.close();
    }

    @Test
    void aStaffUserAndAUserOfTheHomeRealmLogInToTheSameHomeRealmByTheirOwnProvider() throws Exception {
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            String homeUserId = addEntryProvider(home);
            try (Staff staff = new Staff(home)) {
                addStaffProvider(home, staff);

                LoginResult staffResult = browser.loginThroughBroker(home.name(), HOME_CLIENT, STAFF_ALIAS,
                        username, PASSWORD);

                IdToken staffToken = browser.exchange(home.name(), HOME_CLIENT, staffResult.code());
                assertEquals(KeycloakEnvironment.realmUrl(home.name()), staffToken.issuer());
                String linkedId = linkedUserId(home);
                assertEquals(linkedId, staffToken.subject());
                var link = home.resource().users().get(linkedId).getFederatedIdentity().get(0);
                assertEquals(STAFF_ALIAS, link.getIdentityProvider());
                assertEquals(staff.id(), link.getUserId());
            }

            try (Browser other = new Browser()) {
                LoginResult result = other.loginThroughBroker(home.name(), HOME_CLIENT, ENTRY_ALIAS,
                        "member-" + home.name(), PASSWORD);

                IdToken token = other.exchange(home.name(), HOME_CLIENT, result.code());
                assertEquals(homeUserId, token.subject());
                assertEquals(proxyId(entry.name(), home.id(), homeUserId),
                        home.resource().users().get(homeUserId).getFederatedIdentity().get(0).getUserId());
            }
        }
    }

    @Test
    void oneStaffLoginReachesASecondHomeRealmWithoutAnotherLoginPage() throws Exception {
        try (TempRealm first = new TempRealm(); TempRealm second = new TempRealm(); Browser browser = new Browser();
                Staff staff = new Staff(first, second)) {
            first.addPublicClient(HOME_CLIENT);
            second.addPublicClient(HOME_CLIENT);
            addStaffProvider(first, staff);
            addStaffProvider(second, staff);
            browser.exchange(first.name(), HOME_CLIENT,
                    browser.loginThroughBroker(first.name(), HOME_CLIENT, STAFF_ALIAS, username, PASSWORD).code());

            LoginResult result = browser.goThroughBroker(second.name(), HOME_CLIENT, STAFF_ALIAS);

            assertFalse(result.isLoginForm());
            IdToken token = browser.exchange(second.name(), HOME_CLIENT, result.code());
            assertEquals(linkedUserId(second), token.subject());
            assertEquals(KeycloakEnvironment.realmUrl(second.name()), token.issuer());
        }
    }

    @Test
    void theUserCreatedByTheStaffLoginHasNoPasswordAndIsRejectedAtTheEntryRealm() throws Exception {
        try (TempRealm home = new TempRealm(); Browser browser = new Browser(); Staff staff = new Staff(home)) {
            home.addPublicClient(HOME_CLIENT);
            addStaffProvider(home, staff);
            browser.exchange(home.name(), HOME_CLIENT,
                    browser.loginThroughBroker(home.name(), HOME_CLIENT, STAFF_ALIAS, username, PASSWORD).code());
            String linkedId = linkedUserId(home);
            assertEquals(username, home.resource().users().get(linkedId).toRepresentation().getUsername());
            assertEquals(List.of(), home.resource().users().get(linkedId).credentials());

            Logins.assertRejected(entry.name(), username, PASSWORD);
            Logins.assertRejected(entry.name(), username, "another-password");
        }
    }

    private String addEntryProvider(TempRealm home) {
        String clientId = "broker-" + UUID.randomUUID();
        String secret = UUID.randomUUID().toString();
        home.addPublicClient(HOME_CLIENT);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ENTRY_ALIAS)));
        home.addOpenIdProvider(ENTRY_ALIAS, entry.name(), clientId, secret, FLOW);
        home.setPostBrokerLoginFlow(ENTRY_ALIAS, POST_FLOW);
        String userId = home.addUser("member-" + home.name(), PASSWORD, true);
        home.setName(userId, "Home", "Member");
        return userId;
    }

    private static void addStaffProvider(TempRealm home, Staff staff) {
        home.addOpenIdProvider(STAFF_ALIAS, STAFF_REALM, staff.clientId(), staff.secret(), STANDARD_FLOW);
    }

    private static String linkedUserId(TempRealm home) {
        List<UserRepresentation> users = home.resource().users().list();
        assertEquals(1, users.stream().filter(user -> user.getUsername().startsWith("staff-")).count());
        return users.stream().filter(user -> user.getUsername().startsWith("staff-")).findFirst().orElseThrow().getId();
    }

    private final class Staff implements AutoCloseable {

        private final RealmResource realm = ADMIN.realm(STAFF_REALM);
        private final String clientId = "staff-client-" + UUID.randomUUID();
        private final String secret = UUID.randomUUID().toString();
        private final String clientUuid;
        private final String userId;

        Staff(TempRealm... homes) {
            ClientRepresentation client = new ClientRepresentation();
            client.setClientId(clientId);
            client.setPublicClient(false);
            client.setSecret(secret);
            client.setRedirectUris(Arrays.stream(homes)
                    .map(home -> home.brokerEndpoint(STAFF_ALIAS)).toList());
            try (Response response = realm.clients().create(client)) {
                clientUuid = CreatedResponseUtil.getCreatedId(response);
            }
            UserRepresentation user = new UserRepresentation();
            user.setUsername(username);
            user.setEmail(username + "@staff.example");
            user.setEmailVerified(true);
            user.setFirstName("Staff");
            user.setLastName("Member");
            user.setEnabled(true);
            CredentialRepresentation password = new CredentialRepresentation();
            password.setType(CredentialRepresentation.PASSWORD);
            password.setValue(PASSWORD);
            password.setTemporary(false);
            user.setCredentials(List.of(password));
            try (Response response = realm.users().create(user)) {
                userId = CreatedResponseUtil.getCreatedId(response);
            }
        }

        String clientId() {
            return clientId;
        }

        String secret() {
            return secret;
        }

        String id() {
            return userId;
        }

        @Override
        public void close() {
            realm.users().delete(userId).close();
            realm.clients().get(clientUuid).remove();
        }
    }
}
