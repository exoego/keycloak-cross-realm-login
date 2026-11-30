package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.EventRepresentation;

import static net.exoego.keycloak.crossrealm.Logins.CLIENT;
import static net.exoego.keycloak.crossrealm.Logins.assertRejected;
import static net.exoego.keycloak.crossrealm.Logins.logIn;
import static net.exoego.keycloak.crossrealm.Logins.proxyId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordResetIT {

    private static final String FLOW = "cross-realm-reset-flow";
    private static final String SENT = "You should receive an email shortly with further instructions.";
    private static final String OLD = "the-old-password";
    private static final String NEW = "the-new-password";

    private static TempEntryRealm entry;

    private final String username = "reset-" + UUID.randomUUID();

    @BeforeAll
    static void createEntryRealm() {
        entry = TempEntryRealm.withUserStorage();
        entry.addResetCredentialsFlow(FLOW, "cross-realm-reset-email");
        entry.setPasswordResetAllowed(true);
    }

    @AfterAll
    static void closeEntryRealm() {
        entry.close();
    }

    @Test
    void aUserGetsTheResetMailOfTheHomeRealm() {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            home.setDisplayName("Home Of The User");
            home.addUser(username, OLD, true);

            LoginResult result = browser.askToResetPassword(entry.name(), CLIENT, username);

            assertEquals(SENT, result.error());
            Mailbox.Mail mail = awaitMail(address(home));
            assertTrue(mail.link().contains("/realms/" + home.name() + "/login-actions/action-token"), mail.link());
            assertTrue(mail.text().contains("Home Of The User"), mail.text());
            assertEquals(1, Mailbox.mailsTo(address(home)).size());
        }
    }

    @Test
    void theLinkSetsTheNewPasswordInTheHomeRealm() throws Exception {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, OLD, true);
            browser.askToResetPassword(entry.name(), CLIENT, username);
            Mailbox.Mail mail = awaitMail(address(home));

            browser.resetPasswordWithLink(mail.link(), NEW);

            assertTrue(browser.url().startsWith(KeycloakEnvironment.realmUrl(home.name())), browser.url());
            assertEquals(proxyId(entry.name(), home.id(), userId), logIn(entry.name(), username, NEW).subject());
            assertRejected(entry.name(), username, OLD);
        }
    }

    @Test
    void theOldPasswordWorksUntilTheLinkIsUsed() throws Exception {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            String userId = home.addUser(username, OLD, true);
            browser.askToResetPassword(entry.name(), CLIENT, username);
            awaitMail(address(home));

            assertEquals(proxyId(entry.name(), home.id(), userId), logIn(entry.name(), username, OLD).subject());
        }
    }

    @Test
    void aUserInThreeHomeRealmsGetsThreeMailsAndTheLinkChangesOnlyItsRealm() throws Exception {
        try (TempRealm alpha = resettableHome(); TempRealm bravo = resettableHome();
                TempRealm charlie = resettableHome(); Browser browser = new Browser()) {
            String alphaId = alpha.addUser(username, "alpha-old", true);
            String bravoId = bravo.addUser(username, "bravo-old", true);
            String charlieId = charlie.addUser(username, "charlie-old", true);

            browser.askToResetPassword(entry.name(), CLIENT, username);

            Mailbox.Mail alphaMail = awaitMail(address(alpha));
            Mailbox.Mail bravoMail = awaitMail(address(bravo));
            Mailbox.Mail charlieMail = awaitMail(address(charlie));
            assertTrue(alphaMail.link().contains("/realms/" + alpha.name() + "/"), alphaMail.link());
            assertTrue(bravoMail.link().contains("/realms/" + bravo.name() + "/"), bravoMail.link());
            assertTrue(charlieMail.link().contains("/realms/" + charlie.name() + "/"), charlieMail.link());

            browser.resetPasswordWithLink(bravoMail.link(), NEW);

            assertEquals(proxyId(entry.name(), bravo.id(), bravoId), logIn(entry.name(), username, NEW).subject());
            assertRejected(entry.name(), username, "bravo-old");
            assertEquals(proxyId(entry.name(), alpha.id(), alphaId), logIn(entry.name(), username, "alpha-old").subject());
            assertEquals(proxyId(entry.name(), charlie.id(), charlieId),
                    logIn(entry.name(), username, "charlie-old").subject());
        }
    }

    @Test
    void anUnknownIdentifierGetsNoMailAndTheSamePage() {
        String unknown = "nobody-" + UUID.randomUUID() + "@nowhere.example";
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            home.addUser(username, OLD, true);
            String sentPage = pageAfterAsking(browser, username);
            awaitMail(address(home));

            assertEquals(sentPage, pageAfterAsking(browser, unknown));

            Await.staysTrue("no mail", () -> Mailbox.mailsTo(unknown).isEmpty());
        }
    }

    @Test
    void anUnverifiedEmailGetsNoMailAndTheSamePage() {
        try (TempRealm home = resettableHome(); TempRealm other = resettableHome(); Browser browser = new Browser()) {
            home.addUser(username, address(home), false, OLD);
            String otherName = "other-" + UUID.randomUUID();
            other.addUser(otherName, OLD, true);
            String sentPage = pageAfterAsking(browser, otherName);
            awaitMail(otherName + "@" + other.name() + ".example");

            assertEquals(sentPage, pageAfterAsking(browser, username));

            Await.staysTrue("no mail", () -> Mailbox.mailsTo(address(home)).isEmpty());
        }
    }

    @Test
    void aDisabledUserGetsNoMailAndTheSamePage() {
        try (TempRealm home = resettableHome(); TempRealm other = resettableHome(); Browser browser = new Browser()) {
            home.addUser(username, OLD, false);
            String otherName = "other-" + UUID.randomUUID();
            other.addUser(otherName, OLD, true);
            String sentPage = pageAfterAsking(browser, otherName);
            awaitMail(otherName + "@" + other.name() + ".example");

            assertEquals(sentPage, pageAfterAsking(browser, username));

            Await.staysTrue("no mail", () -> Mailbox.mailsTo(address(home)).isEmpty());
        }
    }

    @Test
    void aHomeRealmWithForgotPasswordOffGetsNoMailAndTheSamePage() {
        try (TempRealm home = resettableHome(); TempRealm other = resettableHome(); Browser browser = new Browser()) {
            home.setPasswordResetAllowed(false);
            home.addUser(username, OLD, true);
            String otherName = "other-" + UUID.randomUUID();
            other.addUser(otherName, OLD, true);
            String sentPage = pageAfterAsking(browser, otherName);
            awaitMail(otherName + "@" + other.name() + ".example");

            assertEquals(sentPage, pageAfterAsking(browser, username));

            Await.staysTrue("no mail", () -> Mailbox.mailsTo(address(home)).isEmpty());
        }
    }

    @Test
    void aUserWithNoEmailGetsNoMailAndTheSamePage() {
        try (TempRealm home = resettableHome(); TempRealm other = resettableHome(); Browser browser = new Browser()) {
            home.enableEvents();
            String userId = home.addUser(username, null, true, OLD);
            String otherName = "other-" + UUID.randomUUID();
            other.addUser(otherName, OLD, true);
            String sentPage = pageAfterAsking(browser, otherName);
            awaitMail(otherName + "@" + other.name() + ".example");

            assertEquals(sentPage, pageAfterAsking(browser, username));

            Await.staysTrue("no mail", () -> home.events("SEND_RESET_PASSWORD", userId).isEmpty()
                    && home.events("SEND_RESET_PASSWORD_ERROR", userId).isEmpty());
        }
    }

    @Test
    void aUserWithNoPasswordGetsTheMail() {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            home.addUserWithoutPassword(username);

            LoginResult result = browser.askToResetPassword(entry.name(), CLIENT, username);

            assertEquals(SENT, result.error());
            awaitMail(address(home));
        }
    }

    @Test
    void aPostWithoutTheIdentifierFieldGetsTheStandardError() {
        try (Browser browser = new Browser()) {
            LoginResult result = browser.postResetFormWithoutIdentifier(entry.name(), CLIENT);

            assertEquals("Please specify username.", result.error());
        }
    }

    @Test
    void anEmptyIdentifierGetsTheStandardError() {
        try (Browser browser = new Browser()) {
            LoginResult result = browser.askToResetPassword(entry.name(), CLIENT, " ");

            assertEquals("Please specify username.", result.error());
        }
    }

    @Test
    void sendingTheMailCountsNoFailureInAHomeRealmWithBruteForceProtection() throws Exception {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            home.protectFromBruteForce(1);
            String userId = home.addUser(username, OLD, true);

            browser.askToResetPassword(entry.name(), CLIENT, username);
            awaitMail(address(home));

            Await.staysTrue("no failure", () -> home.numFailures(userId) == 0 && !home.isLockedOut(userId));
            assertEquals(proxyId(entry.name(), home.id(), userId), logIn(entry.name(), username, OLD).subject());
        }
    }

    @Test
    void theHomeRealmWritesTheSendEventWithTheEntryRealm() {
        try (TempRealm home = resettableHome(); Browser browser = new Browser()) {
            home.enableEvents();
            String userId = home.addUser(username, OLD, true);

            browser.askToResetPassword(entry.name(), CLIENT, username);
            awaitMail(address(home));

            Await.until("the event", () -> !home.events("SEND_RESET_PASSWORD", userId).isEmpty());
            List<EventRepresentation> events = home.events("SEND_RESET_PASSWORD", userId);
            assertEquals(1, events.size());
            assertEquals(entry.name(), events.get(0).getDetails().get("entry_realm"));
            assertEquals(username, events.get(0).getDetails().get("username"));
            assertEquals(address(home), events.get(0).getDetails().get("email"));
        }
    }

    @Test
    void aHomeRealmWhoseMailServerDoesNotAnswerDoesNotStopTheMailOfAnotherRealm() {
        try (TempRealm broken = TempRealm.withPrefix("tmp-0-"); TempRealm working = resettableHome();
                Browser browser = new Browser()) {
            assertTrue(broken.name().compareTo(working.name()) < 0);
            prepare(broken);
            broken.useSmtp("localhost", "1");
            broken.enableEvents();
            String brokenId = broken.addUser(username, OLD, true);
            working.addUser(username, OLD, true);
            String other = "other-" + UUID.randomUUID();
            working.addUser(other, OLD, true);
            String sentPage = pageAfterAsking(browser, other);
            awaitMail(other + "@" + working.name() + ".example");

            assertEquals(sentPage, pageAfterAsking(browser, username));

            assertTrue(awaitMail(address(working)).link().contains("/realms/" + working.name() + "/"));
            Await.until("the error event", () -> !broken.events("SEND_RESET_PASSWORD_ERROR", brokenId).isEmpty());
        }
    }

    private String address(TempRealm home) {
        return username + "@" + home.name() + ".example";
    }

    private static String pageAfterAsking(Browser browser, String identifier) {
        LoginResult result = browser.askToResetPassword(entry.name(), CLIENT, identifier);
        return result.error() + "\n" + browser.loginFormShape().replaceAll("tab_id=[^&\"]*", "");
    }

    private static Mailbox.Mail awaitMail(String address) {
        Await.until("a mail to " + address, () -> !Mailbox.mailsTo(address).isEmpty());
        return Mailbox.mailsTo(address).get(0);
    }

    private static TempRealm resettableHome() {
        TempRealm home = new TempRealm();
        prepare(home);
        return home;
    }

    private static void prepare(TempRealm home) {
        home.setPasswordResetAllowed(true);
        Mailbox.deliverTo(home);
    }
}
