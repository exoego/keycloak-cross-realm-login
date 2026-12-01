package net.exoego.keycloak.crossrealm;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.ws.rs.core.UriInfo;

import org.jboss.logging.Logger;
import org.keycloak.authentication.authenticators.util.AuthenticatorUtils;
import org.keycloak.common.ClientConnection;
import org.keycloak.credential.hash.PasswordHashProvider;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.PasswordPolicy;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.services.managers.AuthenticationManager;
import org.keycloak.services.managers.BruteForceProtector;
import org.keycloak.storage.StorageUnavailableException;

final class HomeRealmLogins {

    static final String ENTRY_REALM = "entry_realm";

    private static final Logger LOG = Logger.getLogger(HomeRealmLogins.class);

    private final KeycloakSession session;
    private final RealmModel entryRealm;
    private final ClientConnection connection;
    private final BruteForceProtector protector;

    HomeRealmLogins(KeycloakSession session, RealmModel entryRealm, ClientConnection connection) {
        this.session = session;
        this.entryRealm = entryRealm;
        this.connection = connection;
        this.protector = session.getProvider(BruteForceProtector.class);
    }

    boolean hasPassword(Candidate candidate) {
        return HomeRealmContext.call(session, candidate.realm(),
                () -> candidate.user().credentialManager().isConfiguredFor(PasswordCredentialModel.TYPE));
    }

    HomeAttempt check(Candidate candidate, String password) {
        return HomeRealmContext.callIncludingAfterCompletion(session, candidate.realm(), () -> {
            UserModel user = candidate.user();
            String lockout = lockoutError(candidate);
            // A locked-out user gets a dummy hash, so it costs about the same time and no user federation sees the password.
            boolean valid = false;
            boolean storageAvailable = true;
            if (lockout == null) {
                try {
                    valid = user.credentialManager().isValid(UserCredentialModel.password(password));
                } catch (StorageUnavailableException e) {
                    LOG.warnf("The user storage of the realm %s is unavailable. Its user does not log in.",
                            candidate.realm().getName());
                    storageAvailable = false;
                }
            } else {
                dummyHash(candidate.realm());
            }
            return new HomeAttempt(candidate, valid, user.isEnabled(), lockout, storageAvailable);
        });
    }

    HomeAttempt recheck(Candidate candidate) {
        return HomeRealmContext.call(session, candidate.realm(),
                () -> new HomeAttempt(candidate, true, candidate.user().isEnabled(), lockoutError(candidate), true));
    }

    void recordFailures(List<HomeAttempt> attempts, String identifier) {
        for (HomeAttempt attempt : attempts) {
            RealmModel home = attempt.candidate().realm();
            HomeRealmContext.run(session, home, () -> {
                writeEvent(attempt, identifier);
                if (attempt.countsAsFailure() && home.isBruteForceProtected()) {
                    protector.failedLogin(home, attempt.candidate().user(), connection, uri(), failureCategories());
                }
            });
        }
    }

    void recordEvent(HomeAttempt attempt, String identifier) {
        HomeRealmContext.run(session, attempt.candidate().realm(), () -> writeEvent(attempt, identifier));
    }

    String lockoutError(Candidate candidate) {
        return AuthenticatorUtils.getDisabledByBruteForceEventError(protector, session, candidate.realm(),
                candidate.user());
    }

    private void writeEvent(HomeAttempt attempt, String identifier) {
        new EventBuilder(attempt.candidate().realm(), session, connection)
                .event(EventType.LOGIN)
                .user(attempt.candidate().user())
                .detail(Details.USERNAME, identifier == null ? null : identifier.trim())
                .detail(ENTRY_REALM, entryRealm.getName())
                .error(errorOf(attempt));
    }

    private void dummyHash(RealmModel home) {
        PasswordPolicy policy = home.getPasswordPolicy();
        PasswordHashProvider provider = policy != null && policy.getHashAlgorithm() != null
                ? session.getProvider(PasswordHashProvider.class, policy.getHashAlgorithm())
                : session.getProvider(PasswordHashProvider.class);
        provider.encodedCredential("SlightlyLongerDummyPassword", policy != null ? policy.getHashIterations() : -1);
    }

    private static String errorOf(HomeAttempt attempt) {
        if (attempt.lockoutError() != null) {
            return attempt.lockoutError();
        }
        return attempt.passwordValid() ? Errors.USER_DISABLED : Errors.INVALID_USER_CREDENTIALS;
    }

    private Set<String> failureCategories() {
        return Optional.ofNullable(AuthenticationManager.getAuthenticationCategory(session,
                        CrossRealmPasswordAuthenticatorFactory.ID))
                .map(Collections::singleton)
                .orElse(null);
    }

    private UriInfo uri() {
        return session.getContext().getHttpRequest().getUri();
    }
}
