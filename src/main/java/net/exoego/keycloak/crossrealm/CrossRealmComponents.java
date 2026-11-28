package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.jpa.entities.ComponentEntity;

final class CrossRealmComponents {

    private CrossRealmComponents() {
    }

    static boolean isCrossRealmStorage(KeycloakSession session, String componentId) {
        return realmIdOf(session, componentId).isPresent();
    }

    static Optional<String> realmIdOf(KeycloakSession session, String componentId) {
        ComponentEntity component = session.getProvider(JpaConnectionProvider.class).getEntityManager()
                .find(ComponentEntity.class, componentId);
        if (component == null || !CrossRealmUserStorageProviderFactory.ID.equals(component.getProviderId())) {
            return Optional.empty();
        }
        return Optional.of(component.getRealm().getId());
    }
}
