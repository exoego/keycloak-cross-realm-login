package net.exoego.keycloak.crossrealm;

import java.util.Optional;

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
}
