package net.exoego.keycloak.crossrealm;

import java.util.ArrayList;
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
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.MAX_CANDIDATES;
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

    @Test
    void aStaffUserLogsInAtTheEntryRealmAndEntersAHomeRealmWithoutAnotherLoginPage() throws Exception {
        try (TempRealm staffRealm = searchedStaffRealm(); TempRealm home = new TempRealm();
                Browser browser = new Browser(); Staff staff = new Staff(staffRealm.name(), home)) {
            home.addPublicClient(HOME_CLIENT);
            addStaffProvider(home, staffRealm.name(), staff);

            LoginResult staffResult = browser.loginThroughBroker(staffRealm.name(), HOME_CLIENT, ENTRY_ALIAS,
                    username, PASSWORD);

            IdToken staffToken = browser.exchange(staffRealm.name(), HOME_CLIENT, staffResult.code());
            assertEquals(KeycloakEnvironment.realmUrl(staffRealm.name()), staffToken.issuer());
            assertEquals(staff.id(), staffToken.subject());
            LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, STAFF_ALIAS);
            assertFalse(result.isLoginForm());
            IdToken token = browser.exchange(home.name(), HOME_CLIENT, result.code());
            assertEquals(KeycloakEnvironment.realmUrl(home.name()), token.issuer());
            assertEquals(linkedUserId(home), token.subject());
        }
    }

    @Test
    void aWrongPasswordCountsAFailureForTheStaffUserAndNoneForTheUsersTheStaffLoginCreated() throws Exception {
        try (TempRealm staffRealm = searchedStaffRealm(); TempRealm home = new TempRealm();
                Browser browser = new Browser(); Staff staff = new Staff(staffRealm.name(), home)) {
            home.addPublicClient(HOME_CLIENT);
            home.protectFromBruteForce(5);
            staffRealm.protectFromBruteForce(5);
            addStaffProvider(home, staffRealm.name(), staff);
            browser.exchange(staffRealm.name(), HOME_CLIENT,
                    browser.loginThroughBroker(staffRealm.name(), HOME_CLIENT, ENTRY_ALIAS, username, PASSWORD).code());
            browser.exchange(home.name(), HOME_CLIENT, browser.goThroughBroker(home.name(), HOME_CLIENT, STAFF_ALIAS).code());
            String linkedId = linkedUserId(home);

            Logins.assertRejected(entry.name(), username, "another-password");

            Await.until("the failure of the staff user", () -> staffRealm.numFailures(staff.id()) == 1);
            Await.staysTrue("no failure of the created user", () -> home.numFailures(linkedId) == 0);
        }
    }

    @Test
    void theUsersCreatedByStaffLoginsCountAsCandidatesAndTheLimitRejectsTheStaffUser() throws Exception {
        List<TempRealm> homes = new ArrayList<>();
        try (TempRealm staffRealm = searchedStaffRealm(); Browser browser = new Browser()) {
            for (int i = 0; i < MAX_CANDIDATES + 2; i++) {
                homes.add(new TempRealm());
            }
            try (Staff staff = new Staff(staffRealm.name(), homes.toArray(TempRealm[]::new))) {
                for (TempRealm home : homes) {
                    home.addPublicClient(HOME_CLIENT);
                    addStaffProvider(home, staffRealm.name(), staff);
                }
                browser.exchange(staffRealm.name(), HOME_CLIENT,
                        browser.loginThroughBroker(staffRealm.name(), HOME_CLIENT, ENTRY_ALIAS, username, PASSWORD)
                                .code());
                for (int i = 0; i < MAX_CANDIDATES - 1; i++) {
                    enterHome(browser, homes.get(i));
                }
                assertEquals(username, Logins.logIn(entry.name(), username, PASSWORD).preferredUsername());

                enterHome(browser, homes.get(MAX_CANDIDATES - 1));
                enterHome(browser, homes.get(MAX_CANDIDATES));
                enterHome(browser, homes.get(MAX_CANDIDATES + 1));

                String linkedId = linkedUserId(homes.get(MAX_CANDIDATES));
                assertEquals(List.of(), homes.get(MAX_CANDIDATES).resource().users().get(linkedId).credentials());
                Logins.assertRejected(entry.name(), username, PASSWORD);
                Logins.assertRejected(entry.name(), username, "another-password");
            }
        } finally {
            homes.forEach(TempRealm::close);
        }
    }

    @Test
    void aUsernameMapperKeepsTheStaffUserLoggingInAfterMoreHomeRealmsThanTheLimit() throws Exception {
        List<TempRealm> homes = new ArrayList<>();
        try (TempRealm staffRealm = searchedStaffRealm(); Browser browser = new Browser()) {
            staffRealm.allowLoginWithEmail();
            for (int i = 0; i <= MAX_CANDIDATES; i++) {
                TempRealm home = new TempRealm();
                home.allowLoginWithEmail();
                homes.add(home);
            }
            try (Staff staff = new Staff(staffRealm.name(), homes.toArray(TempRealm[]::new))) {
                for (TempRealm home : homes) {
                    home.addPublicClient(HOME_CLIENT);
                    addStaffProvider(home, staffRealm.name(), staff);
                    home.addUsernameTemplateMapper(STAFF_ALIAS, "staff.${CLAIM.preferred_username}");
                }
                browser.exchange(staffRealm.name(), HOME_CLIENT,
                        browser.loginThroughBroker(staffRealm.name(), HOME_CLIENT, ENTRY_ALIAS, username, PASSWORD)
                                .code());
                for (TempRealm home : homes) {
                    enterHome(browser, home);
                }

                for (TempRealm home : homes) {
                    List<UserRepresentation> created = home.resource().users().searchByUsername("staff." + username, true);
                    assertEquals(1, created.size());
                    assertFalse(created.get(0).isEmailVerified());
                    assertEquals(0, home.resource().users().searchByUsername(username, true).size());
                }
                assertEquals(username, Logins.logIn(entry.name(), username, PASSWORD).preferredUsername());
                assertEquals(username, Logins.logIn(entry.name(), username + "@staff.example", PASSWORD)
                        .preferredUsername());
            }
        } finally {
            homes.forEach(TempRealm::close);
        }
    }

    private TempRealm searchedStaffRealm() {
        TempRealm staffRealm = new TempRealm();
        addEntryProvider(staffRealm);
        return staffRealm;
    }

    private static void enterHome(Browser browser, TempRealm home) throws Exception {
        LoginResult result = browser.goThroughBroker(home.name(), HOME_CLIENT, STAFF_ALIAS);
        assertFalse(result.isLoginForm());
        browser.exchange(home.name(), HOME_CLIENT, result.code());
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
        addStaffProvider(home, STAFF_REALM, staff);
    }

    private static void addStaffProvider(TempRealm home, String staffRealm, Staff staff) {
        home.addOpenIdProvider(STAFF_ALIAS, staffRealm, staff.clientId(), staff.secret(), STANDARD_FLOW);
    }

    private static String linkedUserId(TempRealm home) {
        List<UserRepresentation> users = home.resource().users().list();
        assertEquals(1, users.stream().filter(user -> user.getUsername().startsWith("staff-")).count());
        return users.stream().filter(user -> user.getUsername().startsWith("staff-")).findFirst().orElseThrow().getId();
    }

    private final class Staff implements AutoCloseable {

        private final RealmResource realm;
        private final String clientId = "staff-client-" + UUID.randomUUID();
        private final String secret = UUID.randomUUID().toString();
        private final String clientUuid;
        private final String userId;

        Staff(TempRealm... homes) {
            this(STAFF_REALM, homes);
        }

        Staff(String realmName, TempRealm... homes) {
            realm = ADMIN.realm(realmName);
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
