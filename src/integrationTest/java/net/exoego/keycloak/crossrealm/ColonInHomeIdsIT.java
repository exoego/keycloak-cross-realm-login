package net.exoego.keycloak.crossrealm;

import java.util.UUID;

import jakarta.ws.rs.BadRequestException;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RealmRepresentation;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.ADMIN;
import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ColonInHomeIdsIT {

    private static final String ENTRY = "entry";

    @Test
    void aUserWithAColonInItsIdLogsIn() throws Exception {
        String username = "colon-" + UUID.randomUUID();
        String userId = "u:" + UUID.randomUUID().toString().substring(0, 20);
        try (TempRealm home = new TempRealm()) {
            home.importUserWithId(userId, username, "the-password");

            IdToken token = logIn(ENTRY, username, "the-password");

            assertEquals(proxyId(ENTRY, home.id(), userId), token.subject());
        }
    }

    @Test
    void keycloakRefusesARealmIdWithAColon() {
        RealmRepresentation realm = new RealmRepresentation();
        realm.setId("a:" + UUID.randomUUID().toString().substring(0, 20));
        realm.setRealm("colon-" + UUID.randomUUID());

        assertThrows(BadRequestException.class, () -> ADMIN.realms().create(realm));
    }
}
