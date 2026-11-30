package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.storage.StorageId;

record HomeSubject(String componentId, HomeUserId home) {

    static Optional<HomeSubject> parse(String subject) {
        if (!subject.startsWith("f:") || subject.indexOf(':', 2) < 0) {
            return Optional.empty();
        }
        StorageId storageId = new StorageId(subject);
        return HomeUserId.parse(storageId.getExternalId())
                .map(home -> new HomeSubject(storageId.getProviderId(), home));
    }

    static Optional<HomeSubject> parseOurs(KeycloakSession session, String subject) {
        return parse(subject).filter(parsed -> CrossRealmComponents.isCrossRealmStorage(session, parsed.componentId()));
    }

    boolean names(RealmModel realm, UserModel user) {
        return home.realmId().equals(realm.getId()) && home.userId().equals(user.getId());
    }
}
