package net.exoego.keycloak.crossrealm;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.KEYCLOAK;
import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.MAX_CANDIDATES;
import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MaxCandidatesIT {

    private static final String ENTRY = "entry";

    private final String username = "many-" + UUID.randomUUID();

    @Test
    void anIdentifierWithExactlyTheLimitLogsIn() throws Exception {
        List<TempRealm> homes = new ArrayList<>();
        try {
            for (int i = 0; i < MAX_CANDIDATES; i++) {
                homes.add(new TempRealm());
                homes.get(i).addUser(username, "password-" + i, true);
            }

            assertEquals(username, logIn(ENTRY, username, "password-0").preferredUsername());
        } finally {
            homes.forEach(TempRealm::close);
        }
    }

    @Test
    void anIdentifierOverTheLimitIsRejectedAndCountsNoFailure() {
        List<TempRealm> homes = new ArrayList<>();
        List<String> userIds = new ArrayList<>();
        try {
            for (int i = 0; i <= MAX_CANDIDATES; i++) {
                TempRealm home = new TempRealm();
                homes.add(home);
                home.protectFromBruteForce(5);
                userIds.add(home.addUser(username, "password-" + i, true));
            }

            assertRejected(ENTRY, username, "password-0");
            assertRejected(ENTRY, username, "wrong-password");

            Await.until("the warning", () -> warnings().size() >= 2);
            List<String> warnings = warnings();
            assertEquals(2, warnings.size(), warnings.toString());
            for (String line : warnings) {
                assertFalse(line.contains(username), line);
                for (TempRealm home : homes) {
                    assertFalse(line.contains(home.name()) || line.contains(home.id()), line);
                }
            }
            Await.staysTrue("no failure counted", () -> {
                for (int i = 0; i < homes.size(); i++) {
                    if (homes.get(i).numFailures(userIds.get(i)) != 0) {
                        return false;
                    }
                }
                return true;
            });
        } finally {
            homes.forEach(TempRealm::close);
        }
    }

    private static List<String> warnings() {
        String candidates = " has " + (MAX_CANDIDATES + 1) + " candidates.";
        return KEYCLOAK.getLogs().lines()
                .filter(line -> line.contains(" WARN ") && line.contains(candidates))
                .toList();
    }
}
