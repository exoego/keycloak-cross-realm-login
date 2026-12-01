package net.exoego.keycloak.crossrealm;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.LDAP_DOWN_PORT;
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.LDAP_HANGING_PORT;
import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FederationDownIT {

    private static final String ENTRY = "entry";
    private static final Duration LIMIT = Duration.ofSeconds(15);

    @Test
    void aStoppedDirectoryDoesNotStopTheLocalUserOfAnotherRealm() throws Exception {
        try (LdapDirectory ldap = new LdapDirectory(LDAP_DOWN_PORT)) {
            run(ldap, false);
        }
    }

    @Test
    void aDirectoryThatDoesNotAnswerDoesNotStopTheLocalUserOfAnotherRealm() throws Exception {
        try (LdapDirectory ldap = new LdapDirectory(LDAP_HANGING_PORT)) {
            run(ldap, true);
        }
    }

    private static void run(LdapDirectory ldap, boolean hang) throws Exception {
        String name = "shared-" + UUID.randomUUID();
        LdapDirectory.Users users = ldap.newUsers();
        try (TempRealm ldapRealm = new TempRealm(); TempRealm local = new TempRealm()) {
            users.add(name, name + "@example.com", "ldap-password");
            ldapRealm.protectFromBruteForce(5);
            ldapRealm.importLdapUsers(ldapRealm.addLdapFederation(users));
            String ldapUserId = ldapRealm.resource().users().searchByUsername(name, true).get(0).getId();
            local.addUser(name, "local-password", true);
            if (hang) {
                ldap.hang();
            } else {
                ldap.stop();
            }

            long start = System.nanoTime();
            IdToken token = logIn(ENTRY, name, "local-password");
            assertBounded(start);
            assertEquals(name, token.preferredUsername());
            assertEquals(0, ldapRealm.numFailures(ldapUserId));

            start = System.nanoTime();
            assertRejected(ENTRY, name, "ldap-password");
            assertBounded(start);
            assertEquals(0, ldapRealm.numFailures(ldapUserId));
        }
    }

    private static void assertBounded(long startNanos) {
        assertTrue(Duration.ofNanos(System.nanoTime() - startNanos).compareTo(LIMIT) < 0);
    }
}
