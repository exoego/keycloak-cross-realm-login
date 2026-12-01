package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.broker.oidc.OIDCIdentityProvider;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.models.credential.WebAuthnCredentialModel;
import org.keycloak.representations.AccessTokenResponse;
import org.keycloak.representations.IDToken;
import org.keycloak.services.managers.AuthenticationManager;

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
                .map(realmId -> session.realms().getRealm(realmId))
                .map(entryRealm -> new EntrySession(session, entryRealm, brokerContext));
    }

    boolean isSentByEntryRealm() {
        if (!(brokerContext.getContextData().get(OIDCIdentityProvider.FEDERATED_ACCESS_TOKEN_RESPONSE)
                instanceof AccessTokenResponse response)) {
            return false;
        }
        return Optional.ofNullable(response.getIdToken())
                .map(idToken -> HomeRealmContext.call(session, realm, () -> session.tokens().decode(idToken, IDToken.class)))
                .map(IDToken::getSubject)
                .filter(subject::equals)
                .isPresent();
    }

    static void succeed(AuthenticationFlowContext context, Optional<String> credentialType) {
        if (credentialType.isPresent()) {
            if (PasswordCredentialModel.TYPE.equals(credentialType.get())) {
                context.getAuthenticationSession().setAuthNote(AuthenticationManager.PASSWORD_VALIDATED, "true");
            }
            context.success(credentialType.get());
        } else {
            context.success();
        }
    }

    Optional<String> credentialType() {
        if (brokerContext.getBrokerSessionId() == null) {
            return Optional.empty();
        }
        String sid = sid();
        UserSessionModel userSession = session.sessions().getUserSession(realm, sid);
        if (!isOf(userSession)) {
            userSession = session.sessions().getOfflineUserSession(realm, sid);
        }
        if (!isOf(userSession)) {
            return Optional.empty();
        }
        String method = userSession.getNote(METHOD_NOTE);
        if (PASSWORD.equals(method)) {
            return Optional.of(PasswordCredentialModel.TYPE);
        }
        if (PASSKEY.equals(method)) {
            return Optional.of(WebAuthnCredentialModel.TYPE_PASSWORDLESS);
        }
        return Optional.empty();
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
