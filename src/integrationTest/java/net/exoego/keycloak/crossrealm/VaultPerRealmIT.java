package net.exoego.keycloak.crossrealm;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.testcontainers.images.builder.Transferable;

import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class VaultPerRealmIT {

    private static final String ENTRY = "entry";
    private static final String BIND_SECRET = "${vault.ldap-pw}";

    @Test
    void eachHomeRealmAloneReadsItsOwnVaultSecret() throws Exception {
        String uidA = "only-a-" + UUID.randomUUID();
        String uidB = "only-b-" + UUID.randomUUID();
        try (TempRealm a = new TempRealm(); TempRealm b = new TempRealm()) {
            LdapDirectory.Users usersA = federate(a, "secret-of-a");
            LdapDirectory.Users usersB = federate(b, "secret-of-b");
            usersA.add(uidA, uidA + "@example.com", "password-a");
            usersB.add(uidB, uidB + "@example.com", "password-b");
            a.importLdapUsers(componentOf(a));
            b.importLdapUsers(componentOf(b));

            assertEquals(uidA, logIn(ENTRY, uidA, "password-a").preferredUsername());
            assertEquals(uidB, logIn(ENTRY, uidB, "password-b").preferredUsername());
        }
    }

    @Test
    void theSameIdentifierInTwoHomeRealmsLogsInToOnlyOneOfThem() {
        String uid = "both-" + UUID.randomUUID();
        try (TempRealm a = new TempRealm(); TempRealm b = new TempRealm()) {
            LdapDirectory.Users usersA = federate(a, "secret-of-a");
            LdapDirectory.Users usersB = federate(b, "secret-of-b");
            usersA.add(uid, uid + "@example.com", "password-a");
            usersB.add(uid, uid + "@example.com", "password-b");
            a.importLdapUsers(componentOf(a));
            b.importLdapUsers(componentOf(b));

            assertNotEquals(logsIn(uid, "password-a"), logsIn(uid, "password-b"));
        }
    }

    private static boolean logsIn(String identifier, String password) {
        try (Browser browser = new Browser()) {
            return !browser.login(ENTRY, Logins.CLIENT, identifier, password).isLoginForm();
        }
    }

    private static LdapDirectory.Users federate(TempRealm realm, String secret) {
        KeycloakEnvironment.KEYCLOAK.copyFileToContainer(
                Transferable.of(secret.getBytes(StandardCharsets.UTF_8), 0644),
                KeycloakEnvironment.VAULT_DIR + "/" + realm.name().replace("_", "__") + "_ldap-pw");
        LdapDirectory.Users users = KeycloakEnvironment.LDAP.newUsers();
        String bindDn = KeycloakEnvironment.LDAP.addBindUser(secret);
        realm.addLdapFederation(users, bindDn, BIND_SECRET);
        return users;
    }

    private static String componentOf(TempRealm realm) {
        return realm.resource().components().query(realm.id(), Logins.USER_STORAGE).stream()
                .filter(component -> "ldap".equals(component.getProviderId()))
                .findFirst().orElseThrow().getId();
    }
}
