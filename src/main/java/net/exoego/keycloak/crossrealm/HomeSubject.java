package net.exoego.keycloak.crossrealm;

import java.util.Optional;
import java.util.function.Predicate;

import org.keycloak.storage.StorageId;

final class HomeSubject {

    private HomeSubject() {
    }

    static Optional<HomeUserId> parse(String subject, Predicate<String> isCrossRealmComponent) {
        if (subject == null || !subject.startsWith("f:") || subject.indexOf(':', 2) < 0) {
            return Optional.empty();
        }
        StorageId storageId = new StorageId(subject);
        if (storageId.isLocal() || !isCrossRealmComponent.test(storageId.getProviderId())) {
            return Optional.empty();
        }
        return HomeUserId.parse(storageId.getExternalId());
    }
}
