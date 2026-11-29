package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HomeSubjectTest {

    @Test
    void readsTheComponentTheRealmAndTheUser() {
        assertEquals(Optional.of(new HomeSubject("component-1", new HomeUserId("realm-1", "user-1"))),
                HomeSubject.parse("f:component-1:realm-1:user-1"));
    }

    @Test
    void rejectsALocalId() {
        assertEquals(Optional.empty(), HomeSubject.parse("0a1b2c3d-user"));
    }

    @Test
    void rejectsAShapeThatIsNotAStorageId() {
        assertEquals(Optional.empty(), HomeSubject.parse(""));
        assertEquals(Optional.empty(), HomeSubject.parse("f:component-1"));
    }

    @Test
    void rejectsAnExternalIdWithoutBothParts() {
        assertEquals(Optional.empty(), HomeSubject.parse("f:component-1:realm-1"));
        assertEquals(Optional.empty(), HomeSubject.parse("f:component-1:realm-1:"));
        assertEquals(Optional.empty(), HomeSubject.parse("f:component-1::user-1"));
    }
}
