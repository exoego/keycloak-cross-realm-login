package net.exoego.keycloak.crossrealm;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FederatedUsersIT {

    private static final String ENTRY = "entry";

    @Test
    void anImportedUserLogsInWithTheLdapPassword() throws Exception {
        String uid = "ldap-" + UUID.randomUUID();
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        try (TempRealm home = new TempRealm()) {
            users.add(uid, uid + "@example.com", "ldap-password");
            home.importLdapUsers(home.addLdapFederation(users));
            String homeUserId = home.resource().users().searchByUsername(uid, true).get(0).getId();

            IdToken token = logIn(ENTRY, uid, "ldap-password");

            assertEquals(uid, token.preferredUsername());
            assertEquals(proxyId(ENTRY, home.id(), homeUserId), token.subject());
        }
    }

    @Test
    void aWrongPasswordOfAnImportedUserIsRejected() {
        String uid = "ldap-" + UUID.randomUUID();
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        try (TempRealm home = new TempRealm()) {
            users.add(uid, uid + "@example.com", "ldap-password");
            home.importLdapUsers(home.addLdapFederation(users));

            assertRejected(ENTRY, uid, "not-the-password");
        }
    }

    @Test
    void aUserThatIsNotImportedYetIsFoundAfterTheImport() throws Exception {
        String uid = "ldap-" + UUID.randomUUID();
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        try (TempRealm home = new TempRealm()) {
            String componentId = home.addLdapFederation(users);
            users.add(uid, uid + "@example.com", "ldap-password");

            assertRejected(ENTRY, uid, "ldap-password");

            home.importLdapUsers(componentId);

            assertEquals(uid, logIn(ENTRY, uid, "ldap-password").preferredUsername());
        }
    }

    @Test
    void aLocalUserOfARealmWithAFederationLogsIn() throws Exception {
        String name = "local-" + UUID.randomUUID();
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        try (TempRealm home = new TempRealm()) {
            home.addLdapFederation(users);
            home.addUser(name, "the-password", true);

            assertEquals(name, logIn(ENTRY, name, "the-password").preferredUsername());
        }
    }

    @Test
    void anEmailThatLdapNoLongerCallsVerifiedDoesNotLogIn() throws Exception {
        String uid = "ldap-" + UUID.randomUUID();
        String mail = uid + "@example.com";
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        try (TempRealm home = new TempRealm()) {
            users.add(uid, mail, "ldap-password");
            users.replace(uid, "emailVerifiedFlag", "true");
            String componentId = home.addLdapFederation(users);
            home.mapEmailVerifiedFromLdap(componentId, "emailVerifiedFlag");
            home.importLdapUsers(componentId);
            assertEquals(uid, logIn(ENTRY, mail, "ldap-password").preferredUsername());

            users.replace(uid, "emailVerifiedFlag", "false");

            assertRejected(ENTRY, mail, "ldap-password");
            assertEquals(uid, logIn(ENTRY, uid, "ldap-password").preferredUsername());
        }
    }
}
