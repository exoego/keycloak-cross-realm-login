package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import jakarta.ws.rs.core.Response;

import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.authentication.authenticators.broker.util.PostBrokerLoginConstants;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.broker.oidc.OIDCIdentityProvider;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.events.Errors;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.models.credential.RecoveryAuthnCodesCredentialModel;
import org.keycloak.models.credential.WebAuthnCredentialModel;
import org.keycloak.services.messages.Messages;

final class CrossRealmSessionCleanupAuthenticator implements Authenticator {

    private static final List<String> SECOND_FACTOR_CATEGORIES = List.of(OTPCredentialModel.TYPE,
            WebAuthnCredentialModel.TYPE_TWOFACTOR, RecoveryAuthnCodesCredentialModel.TYPE);

    private static final Logger LOG = Logger.getLogger(CrossRealmSessionCleanupAuthenticator.class);

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        KeycloakSession session = context.getSession();
        SerializedBrokeredIdentityContext serialized = SerializedBrokeredIdentityContext.readFromAuthenticationSession(
                context.getAuthenticationSession(), PostBrokerLoginConstants.PBL_BROKERED_IDENTITY_CONTEXT);
        Objects.requireNonNull(serialized, "The flow runs only after a broker login");
        BrokeredIdentityContext brokerContext = serialized.deserialize(session, context.getAuthenticationSession());
        boolean namesAnotherUser = HomeSubject.parseOurs(session, brokerContext.getId())
                .filter(subject -> !subject.names(context.getRealm(), context.getUser()))
                .isPresent();
        if (namesAnotherUser) {
            LOG.errorf("The identity %s of the identity provider %s does not name the user %s of the realm %s.",
                    brokerContext.getId(), brokerContext.getIdpConfig().getAlias(), context.getUser().getId(),
                    context.getRealm().getName());
            context.getEvent().user(context.getUser()).error(Errors.IDENTITY_PROVIDER_LOGIN_FAILURE);
            context.failureChallenge(AuthenticationFlowError.IDENTITY_PROVIDER_ERROR, context.form()
                    .setError(Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR)
                    .createErrorPage(Response.Status.FORBIDDEN));
            return;
        }
        Optional<EntrySession> entrySession = EntrySession.find(session, context.getRealm(), brokerContext);
        if (entrySession.isEmpty()) {
            context.success();
            return;
        }
        if (!(brokerContext.getIdp() instanceof OIDCIdentityProvider)) {
            stop(context, "The identity provider %s of the realm %s is not of type OpenID Connect. "
                    + "Use an OpenID Connect identity provider for the entry realm.", brokerContext);
            return;
        }
        if (!entrySession.get().isSentByEntryRealm()) {
            stop(context, "The identity provider %s of the realm %s is not the entry realm. "
                    + "Use the entry realm as the identity provider.", brokerContext);
            return;
        }
        if (requiresSecondFactorStep(context) && hasSecondFactorStep(session, context.getRealm(),
                context.getRealm().getBrowserFlow().getId())
                && !hasSecondFactorStep(session, context.getRealm(), brokerContext.getIdpConfig().getPostBrokerLoginFlowId())) {
            stop(context, "The browser flow of the realm %2$s has a second factor step, "
                    + "but the post login flow of the identity provider %1$s has none. "
                    + "Add the second factor to the post login flow, or turn the check off in the step Cross Realm Session Cleanup.",
                    brokerContext);
            return;
        }
        Optional<String> credentialType = entrySession.get().credentialType();
        entrySession.get().remove();
        EntrySession.succeed(context, credentialType);
    }

    private static boolean requiresSecondFactorStep(AuthenticationFlowContext context) {
        return context.getAuthenticatorConfig() == null || !"false".equals(context.getAuthenticatorConfig().getConfig()
                .get(CrossRealmSessionCleanupAuthenticatorFactory.REQUIRE_SECOND_FACTOR_STEP));
    }

    private static boolean hasSecondFactorStep(KeycloakSession session, RealmModel realm, String flowId) {
        return realm.getAuthenticationExecutionsStream(flowId)
                .filter(execution -> execution.getRequirement() != AuthenticationExecutionModel.Requirement.DISABLED)
                .anyMatch(execution -> execution.isAuthenticatorFlow()
                        ? hasSecondFactorStep(session, realm, execution.getFlowId())
                        : isSecondFactor(session, execution));
    }

    private static boolean isSecondFactor(KeycloakSession session, AuthenticationExecutionModel execution) {
        AuthenticatorFactory factory = (AuthenticatorFactory) session.getKeycloakSessionFactory()
                .getProviderFactory(Authenticator.class, execution.getAuthenticator());
        String category = factory.getReferenceCategory();
        return category != null && SECOND_FACTOR_CATEGORIES.contains(category);
    }

    private static void stop(AuthenticationFlowContext context, String message, BrokeredIdentityContext brokerContext) {
        LOG.errorf(message, brokerContext.getIdpConfig().getAlias(), context.getRealm().getName());
        context.getEvent().user(context.getUser()).error(Errors.IDENTITY_PROVIDER_LOGIN_FAILURE);
        context.failureChallenge(AuthenticationFlowError.IDENTITY_PROVIDER_ERROR, context.form()
                .setError(Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR)
                .createErrorPage(Response.Status.BAD_REQUEST));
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
