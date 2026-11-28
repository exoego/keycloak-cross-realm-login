package net.exoego.keycloak.crossrealm;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HomeSubjectTest {

    private static final Set<String> COMPONENTS = Set.of("component-1");

    private static Optional<HomeUserId> parse(String subject) {
        return HomeSubject.parse(subject, COMPONENTS::contains);
    }

    @Test
    void acceptsASubjectOfTheCrossRealmComponent() {
        assertEquals(Optional.of(new HomeUserId("realm-1", "user-1")), parse("f:component-1:realm-1:user-1"));
    }

    @Test
    void rejectsAnotherComponent() {
        assertEquals(Optional.empty(), parse("f:ldap-1:realm-1:user-1"));
    }

    @Test
    void rejectsALocalId() {
        assertEquals(Optional.empty(), parse("0a1b2c3d-user"));
    }

    @Test
    void rejectsAShapeThatIsNotAStorageId() {
        assertEquals(Optional.empty(), parse(null));
        assertEquals(Optional.empty(), parse(""));
        assertEquals(Optional.empty(), parse("f:component-1"));
    }

    @Test
    void rejectsAnExternalIdWithoutBothParts() {
        assertEquals(Optional.empty(), parse("f:component-1:realm-1"));
        assertEquals(Optional.empty(), parse("f:component-1:realm-1:"));
        assertEquals(Optional.empty(), parse("f:component-1::user-1"));
    }
}
