package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.representations.idm.ComponentRepresentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserStorageCachePolicyIT {

    private static final String USER_STORAGE = "org.keycloak.storage.UserStorageProvider";

    @Test
    void theImportedComponentGetsNoCache() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage()) {
            ComponentRepresentation component = entry.resource().components()
                    .query(entry.id(), USER_STORAGE).get(0);
            assertEquals("NO_CACHE", component.getConfig().getFirst("cachePolicy"));
        }
    }

    @Test
    void aMissingPolicyOrTheDefaultBecomesNoCache() {
        try (TempEntryRealm entry = TempEntryRealm.withoutUserStorage()) {
            assertEquals("NO_CACHE", storedPolicy(entry, create(entry, null)));
            assertEquals("NO_CACHE", storedPolicy(entry, create(entry, "DEFAULT")));
        }
    }

    @Test
    void anotherPolicyIsRejectedOnCreateAndOnUpdate() {
        try (TempEntryRealm entry = TempEntryRealm.withoutUserStorage()) {
            ComponentRepresentation rejected = component(entry, "EVICT_DAILY");
            try (Response response = entry.resource().components().add(rejected)) {
                assertEquals(400, response.getStatus());
                assertTrue(response.readEntity(String.class).contains("only with the cache policy NO_CACHE"));
            }

            String id = create(entry, null);
            ComponentRepresentation stored = entry.resource().components().component(id).toRepresentation();
            stored.getConfig().putSingle("cachePolicy", "MAX_LIFESPAN");
            assertThrows(BadRequestException.class,
                    () -> entry.resource().components().component(id).update(stored));
            assertEquals("NO_CACHE", storedPolicy(entry, id));
        }
    }

    private static String create(TempEntryRealm entry, String policy) {
        try (Response response = entry.resource().components().add(component(entry, policy))) {
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    private static ComponentRepresentation component(TempEntryRealm entry, String policy) {
        ComponentRepresentation component = new ComponentRepresentation();
        component.setName("cross-realm-users-" + UUID.randomUUID());
        component.setProviderId("cross-realm-users");
        component.setProviderType(USER_STORAGE);
        component.setParentId(entry.id());
        component.setConfig(new MultivaluedHashMap<>());
        if (policy != null) {
            component.getConfig().put("cachePolicy", List.of(policy));
        }
        return component;
    }

    private static String storedPolicy(TempEntryRealm entry, String id) {
        return entry.resource().components().component(id).toRepresentation().getConfig().getFirst("cachePolicy");
    }
}
