package net.exoego.keycloak.crossrealm;

import java.util.Objects;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.broker.util.PostBrokerLoginConstants;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;

final class CrossRealmSessionCleanupAuthenticator implements Authenticator {

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        KeycloakSession session = context.getSession();
        SerializedBrokeredIdentityContext serialized = SerializedBrokeredIdentityContext.readFromAuthenticationSession(
                context.getAuthenticationSession(), PostBrokerLoginConstants.PBL_BROKERED_IDENTITY_CONTEXT);
        Objects.requireNonNull(serialized, "The flow runs only after a broker login");
        BrokeredIdentityContext brokerContext = serialized.deserialize(session, context.getAuthenticationSession());
        String subject = brokerContext.getId();
        HomeSubject.parse(subject)
                .filter(parsed -> parsed.home().realmId().equals(context.getRealm().getId()))
                .flatMap(parsed -> CrossRealmComponents.realmIdOf(session, parsed.componentId()))
                .map(realmId -> session.realms().getRealm(realmId))
                .ifPresent(entryRealm -> removeSessions(session, entryRealm, sidOf(brokerContext), subject));
        context.success();
    }

    private static String sidOf(BrokeredIdentityContext brokerContext) {
        return brokerContext.getBrokerSessionId().substring(brokerContext.getIdpConfig().getAlias().length() + 1);
    }

    private static void removeSessions(KeycloakSession session, RealmModel entryRealm, String sid, String subject) {
        UserSessionModel userSession = session.sessions().getUserSession(entryRealm, sid);
        if (isOf(userSession, subject)) {
            session.sessions().removeUserSession(entryRealm, userSession);
        }
        UserSessionModel offlineSession = session.sessions().getOfflineUserSession(entryRealm, sid);
        if (isOf(offlineSession, subject)) {
            session.sessions().removeOfflineUserSession(entryRealm, offlineSession);
        }
    }

    private static boolean isOf(UserSessionModel userSession, String subject) {
        return userSession != null && subject.equals(userSession.getUser().getId());
    }

    @Override
    public void action(AuthenticationFlowContext context) {
    }

    @Override
    public boolean requiresUser() {
        return false;
    }

    @Override
    public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
        return false;
    }

    @Override
    public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {
    }

    @Override
    public void close() {
    }
}
