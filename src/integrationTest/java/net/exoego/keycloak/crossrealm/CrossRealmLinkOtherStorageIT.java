package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.representations.idm.ComponentRepresentation;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.NETWORK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrossRealmLinkOtherStorageIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String BASE_DN = "dc=example,dc=org";
    private static final String ADMIN_DN = "cn=admin," + BASE_DN;
    private static final String ADMIN_PASSWORD = "admin";
    private static final String ADMIN_PASSWORD_HASH = "{SSHA}EJjzLaQU7FVT17HQjAWRb3lWY6+quwQE";
    private static final int LDAP_PORT = 3890;

    private static GenericContainer<?> ldap;
    private static TempEntryRealm entry;
    private static String ldapComponentId;

    @BeforeAll
    static void start() {
        ldap = new GenericContainer<>(System.getProperty("openldap.image"))
                .withNetwork(NETWORK)
                .withNetworkAliases("ldap")
                .withEnv("OPENLDAP_BOOTSTRAP_ORGANIZATION", "Example")
                .withEnv("OPENLDAP_BOOTSTRAP_SUFFIX", BASE_DN)
                .withEnv("OPENLDAP_BOOTSTRAP_DATA_ROOT_PASSWORD_HASHED", ADMIN_PASSWORD_HASH)
                .withExposedPorts(LDAP_PORT)
                .waitingFor(Wait.forListeningPort());
        ldap.start();
        entry = TempEntryRealm.withUserStorage();
        ldapComponentId = addLdapStorage(entry);
    }

    @AfterAll
    static void stop() {
        if (entry != null) {
            entry.close();
        }
        if (ldap != null) {
            ldap.stop();
        }
    }

    @Test
    void aUserOfAnotherUserStorageIsNotLinkedToAHomeUser() throws Exception {
        String ldapPassword = "ldap-password";
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            String homeUserId = home.addUser("victim-" + UUID.randomUUID(), "the-password", true);
            home.addPublicClient(HOME_CLIENT);
            home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
            entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
            entry.overrideBrowserFlow(clientId, "browser");
            home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
            String ldapUsername = home.id() + ":" + homeUserId;
            addLdapUser(ldapUsername, ldapPassword);

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, ldapUsername,
                    ldapPassword);

            assertTrue(result.error().contains("Unexpected error"), result.error());
            assertEquals(List.of(), home.resource().users().get(homeUserId).getFederatedIdentity());
            assertEquals(1, home.resource().users().count());
            var entryClient = entry.resource().clients().findByClientId(clientId).get(0);
            assertEquals(1, entry.resource().clients().get(entryClient.getId()).getUserSessions(0, 10).size());
        }
    }

    @Test
    void theEntrySessionOfAUserOfAnotherUserStorageStays() throws Exception {
        String ldapPassword = "ldap-password";
        String secret = UUID.randomUUID().toString();
        String clientId = "broker-" + UUID.randomUUID();
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            String homeUserId = home.addUser("linked-" + UUID.randomUUID(), "the-password", true);
            home.setName(homeUserId, "Link", "User");
            home.addPublicClient(HOME_CLIENT);
            home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
            home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
            entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
            entry.overrideBrowserFlow(clientId, "browser");
            home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
            home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
            String ldapUsername = home.id() + ":" + homeUserId;
            addLdapUser(ldapUsername, ldapPassword);
            home.addFederatedIdentity(homeUserId, ALIAS, "f:" + ldapComponentId + ":" + ldapUsername);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, ldapUsername, ldapPassword).code();

            assertEquals(1, home.resource().users().get(homeUserId).getUserSessions().size());
            var entryClient = entry.resource().clients().findByClientId(clientId).get(0);
            assertEquals(1, entry.resource().clients().get(entryClient.getId()).getUserSessions(0, 10).size());
        }
    }

    private static String addLdapStorage(TempEntryRealm realm) {
        MultivaluedHashMap<String, String> config = new MultivaluedHashMap<>();
        config.putSingle("vendor", "other");
        config.putSingle("connectionUrl", "ldap://ldap:" + LDAP_PORT);
        config.putSingle("authType", "simple");
        config.putSingle("bindDn", ADMIN_DN);
        config.putSingle("bindCredential", ADMIN_PASSWORD);
        config.putSingle("usersDn", BASE_DN);
        config.putSingle("usernameLDAPAttribute", "uid");
        config.putSingle("rdnLDAPAttribute", "uid");
        config.putSingle("uuidLDAPAttribute", "entryUUID");
        config.putSingle("userObjectClasses", "inetOrgPerson");
        config.putSingle("editMode", "READ_ONLY");
        config.putSingle("importEnabled", "false");
        config.putSingle("searchScope", "1");
        ComponentRepresentation component = new ComponentRepresentation();
        component.setName("ldap");
        component.setProviderId("ldap");
        component.setProviderType("org.keycloak.storage.UserStorageProvider");
        component.setParentId(realm.id());
        component.setConfig(config);
        try (Response response = realm.resource().components().add(component)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    private static void addLdapUser(String username, String password)
            throws IOException, InterruptedException {
        String ldif = """
                dn: uid=%1$s,%2$s
                objectClass: inetOrgPerson
                uid: %1$s
                cn: %1$s
                sn: Attacker
                mail: %1$s@example.org
                userPassword: %3$s
                """.formatted(username, BASE_DN, password);
        var result = ldap.execInContainer("sh", "-c",
                "printf '%s' \"$1\" | ldapadd -x -H ldap://localhost:" + LDAP_PORT + " -D '" + ADMIN_DN
                        + "' -w " + ADMIN_PASSWORD, "sh", ldif);
        assertEquals(0, result.getExitCode(), result.getStdout() + result.getStderr());
    }
}
