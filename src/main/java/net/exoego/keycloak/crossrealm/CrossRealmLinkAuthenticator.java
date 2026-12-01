package net.exoego.keycloak.crossrealm;

import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.authenticators.broker.AbstractIdpAuthenticator;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.authentication.authenticators.util.AuthenticatorUtils;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.events.Errors;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.services.messages.Messages;

final class CrossRealmLinkAuthenticator extends AbstractIdpAuthenticator {

    private static final Logger LOG = Logger.getLogger(CrossRealmLinkAuthenticator.class);

    @Override
    protected void authenticateImpl(AuthenticationFlowContext context, SerializedBrokeredIdentityContext serializedCtx,
            BrokeredIdentityContext brokerContext) {
        KeycloakSession session = context.getSession();
        RealmModel realm = context.getRealm();
        Optional<EntrySession> entrySession = EntrySession.find(session, realm, brokerContext);
        if (entrySession.isPresent() && !entrySession.get().isSentByEntryRealm()) {
            LOG.errorf("The identity provider %s of the realm %s is not the entry realm of the identity %s.",
                    brokerContext.getIdpConfig().getAlias(), realm.getName(), brokerContext.getId());
            refuse(context);
            return;
        }
        UserModel user = HomeSubject.parseOurs(session, brokerContext.getId())
                .map(HomeSubject::home)
                .filter(homeUser -> homeUser.realmId().equals(realm.getId()))
                .map(homeUser -> session.users().getUserById(realm, homeUser.userId()))
                .filter(UserModel::isEnabled)
                .orElse(null);
        if (user == null) {
            refuse(context);
            return;
        }
        String lockout = AuthenticatorUtils.getDisabledByBruteForceEventError(context, user);
        if (lockout != null) {
            context.getEvent().clone().user(user).error(lockout);
            context.failureChallenge(AuthenticationFlowError.INVALID_USER, context.form()
                    .setError(Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR)
                    .createErrorPage(Response.Status.FORBIDDEN));
            return;
        }
        context.setUser(user);
        EntrySession.succeed(context, entrySession.flatMap(EntrySession::credentialType));
    }

    private void refuse(AuthenticationFlowContext context) {
        sendFailureChallenge(context, Response.Status.FORBIDDEN, Errors.IDENTITY_PROVIDER_LOGIN_FAILURE,
                Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR, AuthenticationFlowError.INVALID_USER);
    }

    @Override
    protected void actionImpl(AuthenticationFlowContext context, SerializedBrokeredIdentityContext serializedCtx,
            BrokeredIdentityContext brokerContext) {
    }

    @Override
    public boolean requiresUser() {
        return false;
    }

    @Override
    public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
        return false;
    }
}
