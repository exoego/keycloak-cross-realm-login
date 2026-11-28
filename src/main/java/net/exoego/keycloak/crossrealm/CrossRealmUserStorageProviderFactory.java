package net.exoego.keycloak.crossrealm;

import org.keycloak.component.ComponentModel;
import org.keycloak.component.ComponentValidationException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.storage.CacheableStorageProviderModel;
import org.keycloak.storage.UserStorageProviderFactory;

public class CrossRealmUserStorageProviderFactory implements UserStorageProviderFactory<CrossRealmUserStorageProvider> {

    public static final String ID = "cross-realm-users";

    public CrossRealmUserStorageProviderFactory() {
    }

    @Override
    public CrossRealmUserStorageProvider create(KeycloakSession session, ComponentModel model) {
        return new CrossRealmUserStorageProvider(session, model);
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getHelpText() {
        return "Shows the users of the home realms. It stores nothing in this realm.";
    }

    @Override
    public void validateConfiguration(KeycloakSession session, RealmModel realm, ComponentModel model) {
        String policy = model.getConfig().getFirst(CacheableStorageProviderModel.CACHE_POLICY);
        if (policy == null || policy.isBlank() || policy.equals(CacheableStorageProviderModel.CachePolicy.DEFAULT.name())) {
            model.getConfig().putSingle(CacheableStorageProviderModel.CACHE_POLICY,
                    CacheableStorageProviderModel.CachePolicy.NO_CACHE.name());
        } else if (!policy.equals(CacheableStorageProviderModel.CachePolicy.NO_CACHE.name())) {
            throw new ComponentValidationException("The user storage works only with the cache policy NO_CACHE.");
        }
    }
}
