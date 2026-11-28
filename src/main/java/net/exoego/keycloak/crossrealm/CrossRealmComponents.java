package net.exoego.keycloak.crossrealm;

import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.jpa.entities.ComponentEntity;

final class CrossRealmComponents {

    private CrossRealmComponents() {
    }

    static boolean isCrossRealmStorage(KeycloakSession session, String componentId) {
        if (componentId == null || componentId.isEmpty() || componentId.indexOf('\0') >= 0) {
            return false;
        }
        ComponentEntity component = session.getProvider(JpaConnectionProvider.class).getEntityManager()
                .find(ComponentEntity.class, componentId);
        return component != null && CrossRealmUserStorageProviderFactory.ID.equals(component.getProviderId());
    }
}
