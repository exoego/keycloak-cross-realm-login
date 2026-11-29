package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.models.credential.WebAuthnCredentialModel;

final class EntrySession {

    static final String METHOD_NOTE = "cross-realm-login-method";
    static final String PASSWORD = "password";
    static final String PASSKEY = "passkey";

    private final KeycloakSession session;
    private final RealmModel realm;
    private final BrokeredIdentityContext brokerContext;
    private final String subject;

    private EntrySession(KeycloakSession session, RealmModel realm, BrokeredIdentityContext brokerContext) {
        this.session = session;
        this.realm = realm;
        this.brokerContext = brokerContext;
        this.subject = brokerContext.getId();
    }

    static Optional<EntrySession> find(KeycloakSession session, RealmModel homeRealm,
            BrokeredIdentityContext brokerContext) {
        return HomeSubject.parse(brokerContext.getId())
                .filter(parsed -> parsed.home().realmId().equals(homeRealm.getId()))
                .flatMap(parsed -> CrossRealmComponents.realmIdOf(session, parsed.componentId()))
                .map(realmId -> new EntrySession(session, session.realms().getRealm(realmId), brokerContext));
    }

    static void succeed(AuthenticationFlowContext context, Optional<String> credentialType) {
        if (credentialType.isPresent()) {
            context.success(credentialType.get());
        } else {
            context.success();
        }
    }

    Optional<String> credentialType() {
        if (brokerContext.getBrokerSessionId() == null) {
            return Optional.empty();
        }
        UserSessionModel userSession = session.sessions().getUserSession(realm, sid());
        if (!isOf(userSession)) {
            return Optional.empty();
        }
        String method = userSession.getNote(METHOD_NOTE);
        if (method == null) {
            return Optional.empty();
        }
        return Optional.of(PASSKEY.equals(method) ? WebAuthnCredentialModel.TYPE_PASSWORDLESS
                : PasswordCredentialModel.TYPE);
    }

    void remove() {
        String sid = sid();
        UserSessionModel userSession = session.sessions().getUserSession(realm, sid);
        if (isOf(userSession)) {
            session.sessions().removeUserSession(realm, userSession);
        }
        UserSessionModel offlineSession = session.sessions().getOfflineUserSession(realm, sid);
        if (isOf(offlineSession)) {
            session.sessions().removeOfflineUserSession(realm, offlineSession);
        }
    }

    private String sid() {
        return brokerContext.getBrokerSessionId().substring(brokerContext.getIdpConfig().getAlias().length() + 1);
    }

    private boolean isOf(UserSessionModel userSession) {
        return userSession != null && subject.equals(userSession.getUser().getId());
    }
}
