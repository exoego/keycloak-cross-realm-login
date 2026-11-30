package net.exoego.keycloak.crossrealm;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.AuthenticationManagementResource;
import org.keycloak.representations.idm.AuthenticationExecutionInfoRepresentation;
import org.keycloak.representations.idm.AuthenticatorConfigRepresentation;

import static net.exoego.keycloak.crossrealm.Logins.CLIENT;
import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeRealmSecondFactorIT {

    private static final String ALIAS = "entry";
    private static final String HOME_CLIENT = "home-client";
    private static final String SETUP_CLIENT = "setup-client";
    private static final String FLOW = "cross-realm-link-flow";
    private static final String POST_FLOW = "cross-realm-post-flow";
    private static final String OTP_FLOW = "cross-realm-otp-flow";
    private static final String PLAIN_FLOW = "plain-login-flow";
    private static final String PASSWORD = "the-password";
    private static final String WRONG = "not-the-password";
    private static final String SECRET = "a-secret-of-the-home-user";
    private static final int PERIOD_MILLIS = 30_000;

    private final String username = "second-" + UUID.randomUUID();

    @Test
    void theHomeRealmAsksForTheCodeAfterAPasswordLoginAndLogsInWithTheRightCode() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, false);
                Browser browser = new Browser()) {
            String userId = home.addUserWithOtp(username, PASSWORD, SECRET);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(browser.isOtpPage());
            assertTrue(browser.url().startsWith(KeycloakEnvironment.realmUrl(home.name())), browser.url());
            String code = browser.submitOtp(codeAt(System.currentTimeMillis())).code();
            IdToken token = browser.exchange(home.name(), HOME_CLIENT, code);
            assertEquals(userId, token.subject());
            assertEquals(KeycloakEnvironment.realmUrl(home.name()), token.issuer());
        }
    }

    @Test
    void aWrongCodeShowsAnErrorOnTheCodePageAndCountsAsAFailureOfTheHomeUser() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, false);
                Browser browser = new Browser()) {
            String userId = home.addUserWithOtp(username, PASSWORD, SECRET);
            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);
            assertTrue(browser.isOtpPage());

            LoginResult result = browser.submitOtp(wrongCode());

            assertTrue(browser.isOtpPage());
            assertFalse(result.isLoginForm());
            assertEquals("Invalid authenticator code.", result.error());
            Await.until("a failure", () -> home.numFailures(userId) == 1);
        }
    }

    @Test
    void aHomeUserWithoutACodeGetsNoExtraPage() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, false);
                Browser browser = new Browser()) {
            String userId = home.addUser(username, PASSWORD, true);
            home.setName(userId, "Second", "Factor");

            LoginResult result = browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertFalse(browser.isOtpPage());
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, result.code()).subject());
        }
    }

    @Test
    void theHomeRealmAsksForTheCodeAtTheFirstLoginAndAtLaterLogins() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, false);
                Browser browser = new Browser()) {
            home.allowOtpCodeReuse();
            String userId = home.addUserWithOtp(username, PASSWORD, SECRET);

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);
            assertTrue(browser.isOtpPage());
            browser.submitOtp(codeAt(System.currentTimeMillis())).code();
            assertEquals(1, home.resource().users().get(userId).getFederatedIdentity().size());
            browser.clearCookies();

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);
            assertTrue(browser.isOtpPage());
            String code = browser.submitOtp(codeAt(System.currentTimeMillis())).code();
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, code).subject());
        }
    }

    @Test
    void aPasskeyLoginSkipsTheCodePageAtTheFirstAndLaterLoginsAndAPasswordLoginDoesNot() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, true);
                Browser browser = new Browser()) {
            entry.allowPasskeys();
            browser.addVirtualAuthenticator();
            String userId = registerPasskeyOfUserWithCode(home, browser);

            LoginResult first = browser.loginWithPasskeyThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertFalse(browser.isOtpPage());
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, first.code()).subject());
            browser.clearCookies();

            LoginResult later = browser.loginWithPasskeyThroughBroker(home.name(), HOME_CLIENT, ALIAS);

            assertFalse(browser.isOtpPage());
            assertEquals(userId, browser.exchange(home.name(), HOME_CLIENT, later.code()).subject());
            browser.clearCookies();

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);
            assertTrue(browser.isOtpPage());
        }
    }

    @Test
    void thePasswordFailuresOfTheHomeUserResetOnlyAfterTheCodeIsRight() {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm home = brokeredHome(entry, false);
                Browser browser = new Browser()) {
            String userId = home.addUserWithOtp(username, PASSWORD, SECRET);
            assertRejected(browser.login(entry.name(), CLIENT, username, WRONG));
            Await.until("one failure", () -> home.numFailures(userId) == 1);
            browser.clearCookies();

            browser.loginThroughBroker(home.name(), HOME_CLIENT, ALIAS, username, PASSWORD);

            assertTrue(browser.isOtpPage());
            Await.staysTrue("one failure on the code page", () -> home.numFailures(userId) == 1);
            browser.submitOtp(codeAt(System.currentTimeMillis())).code();
            Await.until("no failure after the code", () -> home.numFailures(userId) == 0);
        }
    }

    private String registerPasskeyOfUserWithCode(TempRealm home, Browser browser) {
        home.addPublicClient(SETUP_CLIENT);
        home.addFirstBrokerLoginFlow(PLAIN_FLOW, "auth-username-password-form");
        home.overrideBrowserFlow(SETUP_CLIENT, PLAIN_FLOW);
        home.allowPasskeys();
        String userId = home.addUserWithOtp(username, PASSWORD, SECRET);
        home.setName(userId, "Pass", "Key");
        home.requireAction(userId, "webauthn-register-passwordless");
        browser.loginAndRegisterPasskey(home.name(), SETUP_CLIENT, username, PASSWORD).code();
        browser.clearCookies();
        return userId;
    }

    private TempRealm brokeredHome(TempEntryRealm entry, boolean skipForPasskey) {
        TempRealm home = new TempRealm();
        String clientId = "broker-" + UUID.randomUUID();
        String secret = UUID.randomUUID().toString();
        home.protectFromBruteForce(5);
        home.addFirstBrokerLoginFlow(FLOW, "cross-realm-link");
        entry.addConfidentialClient(clientId, secret, List.of(home.brokerEndpoint(ALIAS)));
        home.addOpenIdProvider(ALIAS, entry.name(), clientId, secret, FLOW);
        home.addPostBrokerLoginFlow(POST_FLOW, "cross-realm-session-cleanup", 1);
        addOtpSubflow(home, skipForPasskey);
        home.setPostBrokerLoginFlow(ALIAS, POST_FLOW);
        home.addPublicClient(HOME_CLIENT);
        return home;
    }

    private static void addOtpSubflow(TempRealm home, boolean skipForPasskey) {
        AuthenticationManagementResource flows = home.resource().flows();
        flows.addExecutionFlow(POST_FLOW,
                Map.of("alias", OTP_FLOW, "type", "basic-flow", "provider", "basic-flow", "description", ""));
        flows.addExecution(OTP_FLOW, Map.of("provider", "conditional-user-configured"));
        if (skipForPasskey) {
            flows.addExecution(OTP_FLOW, Map.of("provider", "conditional-credential"));
        }
        flows.addExecution(OTP_FLOW, Map.of("provider", "auth-otp-form"));
        for (AuthenticationExecutionInfoRepresentation execution : flows.getExecutions(POST_FLOW)) {
            if (OTP_FLOW.equals(execution.getDisplayName())) {
                execution.setRequirement("CONDITIONAL");
                flows.updateExecutions(POST_FLOW, execution);
            }
        }
        for (AuthenticationExecutionInfoRepresentation execution : flows.getExecutions(OTP_FLOW)) {
            execution.setRequirement("REQUIRED");
            flows.updateExecutions(OTP_FLOW, execution);
            if ("conditional-credential".equals(execution.getProviderId())) {
                AuthenticatorConfigRepresentation config = new AuthenticatorConfigRepresentation();
                config.setAlias("not-a-passkey-" + UUID.randomUUID());
                config.setConfig(Map.of("credentials", "webauthn-passwordless", "included", "false"));
                try (Response response = flows.newExecutionConfig(execution.getId(), config)) {
                    assertEquals(201, response.getStatus(), response.readEntity(String.class));
                }
            }
        }
    }

    private static String wrongCode() {
        int right = Integer.parseInt(codeAt(System.currentTimeMillis()));
        int next = Integer.parseInt(codeAt(System.currentTimeMillis() + PERIOD_MILLIS));
        int previous = Integer.parseInt(codeAt(System.currentTimeMillis() - PERIOD_MILLIS));
        int wrong = 0;
        while (wrong == right || wrong == next || wrong == previous) {
            wrong++;
        }
        return String.format(Locale.ROOT, "%06d", wrong);
    }

    private static String codeAt(long millis) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(millis / PERIOD_MILLIS).array());
            int offset = hash[hash.length - 1] & 0xf;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
