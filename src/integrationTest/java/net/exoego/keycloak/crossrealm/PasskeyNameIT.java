package net.exoego.keycloak.crossrealm;

import java.util.UUID;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.ResourceLock;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PasskeyNameIT {

    private static final String THEME = "cross-realm-passkey";
    private static final String PASSWORD = "the-password";

    private final String username = "person-" + UUID.randomUUID();

    @Test
    void aHomeRealmWithTheThemeNamesThePasskeyByTheUsernameAndTheRealmLabel() throws Exception {
        try (TempRealm first = new TempRealm(); TempRealm second = new TempRealm(); Browser browser = new Browser()) {
            first.setDisplayName("Clinic A");
            first.setLoginTheme(THEME);
            second.setLoginTheme(THEME);
            VirtualAuthenticator authenticator = browser.addVirtualAuthenticator();

            Logins.registerPasskey(first, browser, username, PASSWORD);
            JsonObject firstCredential = authenticator.credentials().get(0);
            Logins.registerPasskey(second, browser, username, PASSWORD);
            JsonObject secondCredential = authenticator.credentials().stream()
                    .filter(credential -> !credential.get("credentialId").equals(firstCredential.get("credentialId")))
                    .findFirst().orElseThrow();

            assertNames(username + " @ Clinic A", firstCredential);
            assertNames(username + " @ " + second.name(), secondCredential);
        }
    }

    @Test
    void aHomeRealmWithoutTheThemeKeepsTheUsername() throws Exception {
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            home.setDisplayName("Clinic A");
            VirtualAuthenticator authenticator = browser.addVirtualAuthenticator();

            Logins.registerPasskey(home, browser, username, PASSWORD);

            assertNames(username, authenticator.credentials().get(0));
        }
    }

    @Test
    void quotesAndBackslashesInTheRealmLabelDoNotBreakThePage() throws Exception {
        String label = "Clinic \"A\" \\ 'x' </script> ${y} <#z>";
        try (TempRealm home = new TempRealm(); Browser browser = new Browser()) {
            home.setDisplayName(label);
            home.setLoginTheme(THEME);
            VirtualAuthenticator authenticator = browser.addVirtualAuthenticator();

            Logins.registerPasskey(home, browser, username, PASSWORD);

            assertNames(username + " @ " + label, authenticator.credentials().get(0));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "browser.chooser", matches = "true")
    @ResourceLock("os-keyboard")
    void theChooserOfChromeShowsTheRealmLabelAndLetsThePersonPickByIt() throws Exception {
        try (TempEntryRealm entry = TempEntryRealm.withUserStorage(); TempRealm first = new TempRealm();
                TempRealm second = new TempRealm(); Browser registering = new Browser();
                Browser browser = Browser.withChooser()) {
            entry.allowPasskeys();
            first.setDisplayName("Clinic A");
            second.setDisplayName("Clinic B");
            first.setLoginTheme(THEME);
            second.setLoginTheme(THEME);
            VirtualAuthenticator source = registering.addVirtualAuthenticator();
            String firstUserId = Logins.registerPasskey(first, registering, username, PASSWORD);
            String secondUserId = Logins.registerPasskey(second, registering, username, PASSWORD);
            VirtualAuthenticator authenticator = browser.addVirtualAuthenticator(true);
            for (JsonObject credential : source.credentials()) {
                authenticator.add(credential);
            }

            String pickedSecond = browser.exchange(entry.name(), Logins.CLIENT,
                    browser.loginWithPasskeyChooser(entry.name(), Logins.CLIENT, username,
                            username + " @ Clinic B").code()).subject();
            browser.clearCookies();
            String pickedFirst = browser.exchange(entry.name(), Logins.CLIENT,
                    browser.loginWithPasskeyChooser(entry.name(), Logins.CLIENT, username,
                            username + " @ Clinic A").code()).subject();

            assertEquals(Logins.proxyId(entry.name(), second.id(), secondUserId), pickedSecond);
            assertEquals(Logins.proxyId(entry.name(), first.id(), firstUserId), pickedFirst);
        }
    }

    private static void assertNames(String expected, JsonObject credential) {
        assertEquals(expected, credential.get("userName").getAsString());
        assertEquals(expected, credential.get("userDisplayName").getAsString());
    }
}
