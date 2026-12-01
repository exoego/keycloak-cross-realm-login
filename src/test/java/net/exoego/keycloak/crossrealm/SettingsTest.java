package net.exoego.keycloak.crossrealm;

import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsTest {

    @Test
    void splitsTheIdsAtCommas() {
        assertEquals(Set.of("a", "b"), Settings.of("a,b", null).excludedRealmIds());
    }

    @Test
    void trimsTheIdsAndIgnoresBlankEntries() {
        assertEquals(Set.of("a", "b"), Settings.of(" a, b ,,  , a ", null).excludedRealmIds());
    }

    @Test
    void trimsAFullWidthSpace() {
        assertEquals(Set.of("a", "b"), Settings.of("a,\u3000b\u3000,\u3000", null).excludedRealmIds());
    }

    @Test
    void excludesNoRealmWithoutTheSetting() {
        assertEquals(Set.of(), Settings.of(null, null).excludedRealmIds());
        assertEquals(Set.of(), Settings.of("", null).excludedRealmIds());
        assertEquals(Set.of(), Settings.of(" , ", null).excludedRealmIds());
    }

    @Test
    void allowsTenCandidatesWithoutTheSetting() {
        assertEquals(10, Settings.of(null, null).maxCandidates());
    }

    @Test
    void takesTheMaximumOfCandidates() {
        assertEquals(1, Settings.of(null, "1").maxCandidates());
        assertEquals(25, Settings.of(null, " 25 ").maxCandidates());
    }

    @Test
    void refusesAMaximumThatIsNotAWholeNumberOfOneOrMore() {
        for (String value : new String[] {"0", "-1", "ten", "", " ", "2.5", "99999999999"}) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                    () -> Settings.of(null, value), value);
            assertTrue(failure.getMessage().contains("max-candidates"), failure.getMessage());
        }
    }
}
