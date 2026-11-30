package net.exoego.keycloak.crossrealm;

import org.keycloak.authentication.authenticators.browser.WebAuthnPasswordlessAuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.RealmModel;

final class HomeRealmOffersPasskeys {

    private HomeRealmOffersPasskeys() {
    }

    static boolean offers(RealmModel realm) {
        return Boolean.TRUE.equals(realm.getWebAuthnPolicyPasswordless().isPasskeysEnabled())
                || hasStep(realm, realm.getBrowserFlow().getId());
    }

    private static boolean hasStep(RealmModel realm, String flowId) {
        return realm.getAuthenticationExecutionsStream(flowId)
                .filter(AuthenticationExecutionModel::isEnabled)
                .anyMatch(execution -> execution.isAuthenticatorFlow()
                        ? hasStep(realm, execution.getFlowId())
                        : WebAuthnPasswordlessAuthenticatorFactory.PROVIDER_ID.equals(execution.getAuthenticator()));
    }
}
