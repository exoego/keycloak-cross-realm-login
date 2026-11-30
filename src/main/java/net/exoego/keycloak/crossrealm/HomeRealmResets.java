package net.exoego.keycloak.crossrealm;

import java.util.concurrent.TimeUnit;

import jakarta.ws.rs.core.UriInfo;

import org.keycloak.authentication.actiontoken.resetcred.ResetCredentialsActionToken;
import org.jboss.logging.Logger;
import org.keycloak.common.ClientConnection;
import org.keycloak.common.util.Time;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.services.resources.LoginActionsService;

final class HomeRealmResets {

    private static final Logger LOG = Logger.getLogger(HomeRealmResets.class);

    private final KeycloakSession session;
    private final RealmModel entryRealm;
    private final ClientConnection connection;

    HomeRealmResets(KeycloakSession session, RealmModel entryRealm, ClientConnection connection) {
        this.session = session;
        this.entryRealm = entryRealm;
        this.connection = connection;
    }

    void send(Candidate candidate, String identifier) {
        HomeRealmContext.run(session, candidate.realm(), () -> sendInHomeRealm(candidate, identifier));
    }

    private void sendInHomeRealm(Candidate candidate, String identifier) {
        RealmModel home = candidate.realm();
        UserModel user = candidate.user();
        String email = user.getEmail();
        if (!home.isResetPasswordAllowed() || !user.isEnabled() || !user.isEmailVerified()
                || email == null || email.isBlank()) {
            return;
        }
        int lifespan = home.getActionTokenGeneratedByUserLifespan(ResetCredentialsActionToken.TOKEN_TYPE);
        ResetCredentialsActionToken token = new ResetCredentialsActionToken(user.getId(), email,
                Math.toIntExact(Time.currentTimeSeconds() + lifespan), null, null);
        UriInfo uri = session.getContext().getUri();
        String link = LoginActionsService.actionTokenProcessor(uri)
                .queryParam(Constants.KEY, token.serialize(session, home, uri))
                .build(home.getName())
                .toString();
        EventBuilder event = new EventBuilder(home, session, connection)
                .event(EventType.SEND_RESET_PASSWORD)
                .user(user)
                .detail(Details.USERNAME, identifier.trim())
                .detail(Details.EMAIL, email)
                .detail(HomeRealmLogins.ENTRY_REALM, entryRealm.getName());
        try {
            session.getProvider(EmailTemplateProvider.class)
                    .setRealm(home)
                    .setUser(user)
                    .sendPasswordReset(link, TimeUnit.SECONDS.toMinutes(lifespan));
            event.success();
        } catch (EmailException e) {
            LOG.error("Failed to send the reset password email", e);
            event.detail(Details.REASON, e.getMessage()).error(Errors.EMAIL_SEND_FAILED);
        }
    }
}
