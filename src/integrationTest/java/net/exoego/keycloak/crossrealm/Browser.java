package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.JsonObject;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.LoadState;
import com.sun.net.httpserver.HttpServer;

final class Browser implements AutoCloseable {

    static final String REDIRECT_URI = "http://127.0.0.1:" + ClientApp.PORT + "/callback";

    static final boolean HEADED = Boolean.getBoolean("browser.headed");

    private static final String LOGIN_FORM = "form#kc-form-login";
    private static final String PASSKEY_REGISTER_BUTTON = "#registerWebAuthn";
    private static final String PASSKEY_BUTTON = "#authenticateWebAuthnButton";
    private static final String CHOOSER = "form#cross-realm-choices";
    private static final String OTP_FORM = "form#kc-otp-login-form";
    private static final String LINK_CONFIRM_BUTTON = "#kc-continue";
    private static final String PASSWORD_UPDATE_FORM = "form#kc-passwd-update-form";
    private static final String MESSAGE_SELECTOR = "#input-error, #kc-error-message, .kc-feedback-text";
    private static final String STEP_END_SELECTOR = MESSAGE_SELECTOR + ", " + CHOOSER + ", " + OTP_FORM;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final BrowserContext context;
    private final Page page;
    private final AutoCloseable owner;

    Browser() {
        this(Chromium.get().newContext());
    }

    Browser(String locale) {
        this(Chromium.get().newContext(new com.microsoft.playwright.Browser.NewContextOptions().setLocale(locale)));
    }

    private Browser(BrowserContext context) {
        this(context, () -> { });
    }

    private Browser(BrowserContext context, AutoCloseable owner) {
        this.context = context;
        this.page = context.newPage();
        this.owner = owner;
    }

    static Browser withChooser() {
        Playwright playwright = Playwright.create();
        try {
            BrowserType.LaunchOptions options = new BrowserType.LaunchOptions().setHeadless(false);
            if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux")) {
                Map<String, String> env = new HashMap<>(System.getenv());
                env.put("ACCESSIBILITY_ENABLED", "1");
                options.setEnv(env).setArgs(List.of("--force-renderer-accessibility"));
            }
            com.microsoft.playwright.Browser chromium = playwright.chromium().launch(options);
            return new Browser(chromium.newContext(), playwright);
        } catch (RuntimeException e) {
            playwright.close();
            throw e;
        }
    }

    void open(String realm, String clientId) {
        open(realm, clientId, "");
    }

    Object evaluate(String expression) {
        return page.evaluate(expression);
    }

    LoginResult login(String realm, String clientId, String username, String password) {
        return login(realm, clientId, username, password, "");
    }

    LoginResult loginThroughBroker(String realm, String clientId, String alias, String username, String password) {
        return login(realm, clientId, username, password, "&kc_idp_hint=" + encode(alias));
    }

    LoginResult goThroughBroker(String realm, String clientId, String alias) {
        open(realm, clientId, "&kc_idp_hint=" + encode(alias));
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    LoginResult visit(String realm, String clientId) {
        open(realm, clientId, "");
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    LoginResult askWithoutPage(String realm, String clientId) {
        return askWithoutPage(realm, clientId, "");
    }

    LoginResult askWithoutPageThroughBroker(String realm, String clientId, String alias) {
        return askWithoutPage(realm, clientId, "&kc_idp_hint=" + encode(alias));
    }

    private LoginResult askWithoutPage(String realm, String clientId, String extraQuery) {
        open(realm, clientId, extraQuery + "&prompt=none");
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    void logout(String realm, String idToken) {
        page.navigate(KeycloakEnvironment.realmUrl(realm) + "/protocol/openid-connect/logout"
                + "?id_token_hint=" + encode(idToken));
        page.waitForLoadState(LoadState.LOAD);
    }

    LoginResult loginAgain(String realm, String clientId, String username, String password) {
        return login(realm, clientId, username, password, "&prompt=login");
    }

    private LoginResult login(String realm, String clientId, String username, String password, String extraQuery) {
        open(realm, clientId, extraQuery);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        if (!page.url().startsWith(REDIRECT_URI) && page.locator(LOGIN_FORM).count() > 0) {
            page.locator("#username").fill(username);
            page.locator("#password").fill(password);
            page.locator("#kc-login").click();
            waitForEnd(STEP_END_SELECTOR);
        }
        return result();
    }

    LoginResult loginAndRegisterPasskey(String realm, String clientId, String username, String password) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.locator("#username").fill(username);
        page.locator("#password").fill(password);
        page.locator("#kc-login").click();
        waitForEnd(PASSKEY_REGISTER_BUTTON + ", " + STEP_END_SELECTOR);
        page.waitForLoadState(LoadState.DOMCONTENTLOADED);
        markPage();
        page.locator(PASSKEY_REGISTER_BUTTON).click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult loginWithPasskey(String realm, String clientId) {
        return loginWithPasskey(realm, clientId, "");
    }

    LoginResult loginWithPasskeyThroughBroker(String realm, String clientId, String alias) {
        return loginWithPasskey(realm, clientId, "&kc_idp_hint=" + encode(alias));
    }

    private LoginResult loginWithPasskey(String realm, String clientId, String extraQuery) {
        open(realm, clientId, extraQuery);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.waitForLoadState(LoadState.DOMCONTENTLOADED);
        markPage();
        page.locator(PASSKEY_BUTTON).click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult loginWithPasskeyChooser(String realm, String clientId, String username, int index) {
        return loginWithPasskeyChooser(realm, clientId, () -> PasskeyChooser.pick(username, index));
    }

    LoginResult loginWithPasskeyChooser(String realm, String clientId, String username, String passkeyName) {
        return loginWithPasskeyChooser(realm, clientId, () -> PasskeyChooser.pickNamed(username, passkeyName));
    }

    private LoginResult loginWithPasskeyChooser(String realm, String clientId, Runnable pick) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.waitForLoadState(LoadState.DOMCONTENTLOADED);
        markPage();
        page.locator(PASSKEY_BUTTON).click();
        pick.run();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    void impersonate(String realm, String userId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(KeycloakEnvironment.KEYCLOAK.getAuthServerUrl()
                        + "/admin/realms/" + realm + "/users/" + encode(userId) + "/impersonation"))
                .header("Authorization", "Bearer " + KeycloakEnvironment.ADMIN.tokenManager().getAccessTokenString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("The impersonation answered " + response.statusCode() + ": " + response.body());
        }
        String host = URI.create(KeycloakEnvironment.KEYCLOAK.getAuthServerUrl()).getHost();
        context.addCookies(response.headers().allValues("Set-Cookie").stream()
                .map(header -> header.split(";", 2)[0].split("=", 2))
                .map(pair -> new Cookie(pair[0], pair[1]).setDomain(host).setPath("/realms/" + realm + "/")
                        .setSecure(true))
                .toList());
    }

    LoginResult askToResetPassword(String realm, String clientId, String identifier) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.locator("a[href*='reset-credentials']").click();
        page.locator("#username").fill(identifier);
        markPage();
        page.locator("#kc-form-buttons").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult postResetFormWithoutIdentifier(String realm, String clientId) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.locator("a[href*='reset-credentials']").click();
        page.locator("#username").evaluate("input => input.remove()");
        markPage();
        page.locator("#kc-form-buttons").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    void resetPasswordWithLink(String link, String newPassword) {
        page.navigate(link);
        page.locator("#password-new").fill(newPassword);
        page.locator("#password-confirm").fill(newPassword);
        markPage();
        page.locator("#kc-submit").click();
        page.waitForFunction("() => window.stale !== true");
    }

    boolean isOtpPage() {
        return page.locator(OTP_FORM).count() > 0;
    }

    LoginResult submitOtp(String code) {
        page.locator("#otp").fill(code);
        markPage();
        page.locator("#kc-login").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    void clearCookies() {
        context.clearCookies();
    }

    VirtualAuthenticator addVirtualAuthenticator() {
        return addVirtualAuthenticator(false);
    }

    VirtualAuthenticator addVirtualAuthenticator(boolean enableUi) {
        CDPSession session = context.newCDPSession(page);
        JsonObject enable = new JsonObject();
        enable.addProperty("enableUI", enableUi);
        session.send("WebAuthn.enable", enable);
        JsonObject options = new JsonObject();
        options.addProperty("protocol", "ctap2");
        options.addProperty("transport", "internal");
        options.addProperty("hasResidentKey", true);
        options.addProperty("hasUserVerification", true);
        options.addProperty("isUserVerified", true);
        options.addProperty("automaticPresenceSimulation", true);
        JsonObject params = new JsonObject();
        params.add("options", options);
        String id = session.send("WebAuthn.addVirtualAuthenticator", params).get("authenticatorId").getAsString();
        return new VirtualAuthenticator(session, id);
    }

    LoginResult loginWithoutUsername(String realm, String clientId, String password) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.locator("#username").evaluate("field => field.remove()");
        page.locator("#password").fill(password);
        page.locator("#kc-login").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult loginAndUpdatePassword(String realm, String clientId, String username, String password,
            String newPassword) {
        open(realm, clientId, "&kc_action=UPDATE_PASSWORD");
        page.locator("#username").fill(username);
        page.locator("#password").fill(password);
        page.locator("#kc-login").click();
        page.locator("#password-new").fill(newPassword);
        page.locator("#password-confirm").fill(newPassword);
        page.locator("#kc-submit").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult linkIdentityProvider(String realm, String clientId, String alias, String username, String password) {
        open(realm, clientId, "&kc_action=" + encode("idp_link:" + alias));
        waitForEnd(LINK_CONFIRM_BUTTON + ", " + STEP_END_SELECTOR);
        markPage();
        page.locator(LINK_CONFIRM_BUTTON).click();
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        if (!page.url().startsWith(REDIRECT_URI) && page.locator(LOGIN_FORM).count() > 0) {
            page.locator("#username").fill(username);
            page.locator("#password").fill(password);
            page.locator("#kc-login").click();
            waitForEnd(STEP_END_SELECTOR);
        }
        return result();
    }

    LoginResult loginToPasswordUpdate(String realm, String clientId, String username, String password) {
        return loginToPasswordUpdate(realm, clientId, "", username, password);
    }

    LoginResult loginThroughBrokerToPasswordUpdate(String realm, String clientId, String alias, String username,
            String password) {
        return loginToPasswordUpdate(realm, clientId, "&kc_idp_hint=" + encode(alias), username, password);
    }

    private LoginResult loginToPasswordUpdate(String realm, String clientId, String extraQuery, String username,
            String password) {
        open(realm, clientId, extraQuery);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        page.locator("#username").fill(username);
        page.locator("#password").fill(password);
        page.locator("#kc-login").click();
        waitForEnd(PASSWORD_UPDATE_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    boolean isPasswordUpdatePage() {
        return page.locator(PASSWORD_UPDATE_FORM).count() > 0;
    }

    LoginResult updatePassword(String newPassword) {
        page.locator("#password-new").fill(newPassword);
        page.locator("#password-confirm").fill(newPassword);
        markPage();
        page.locator("#kc-submit").click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    List<Choice> choices() {
        return page.locator(CHOOSER + " button").all().stream()
                .map(button -> new Choice(text(button.locator(".choice-label")), text(button.locator(".choice-realm"))))
                .toList();
    }

    record Choice(String label, String realmName) {
    }

    String title() {
        return text(page.locator("#kc-page-title"));
    }

    String chooserHtml() {
        return (String) page.locator(CHOOSER).evaluate("form => form.outerHTML");
    }

    int count(String selector) {
        return page.locator(selector).count();
    }

    String attemptedUsername() {
        var field = page.locator("#kc-attempted-username");
        return field.count() == 0 ? null : field.inputValue();
    }

    LoginResult restartLogin() {
        markPage();
        page.locator("#reset-login").click();
        waitForEnd(LOGIN_FORM);
        return result();
    }

    LoginResult reopenFlowPage() {
        String action = page.locator(CHOOSER).getAttribute("action");
        markPage();
        page.navigate(action);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    LoginResult choose(int index) {
        markPage();
        page.locator(CHOOSER + " button").nth(index).click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult chooseWithValue(int index, String value) {
        var button = page.locator(CHOOSER + " button").nth(index);
        button.evaluate("(element, value) => element.value = value", value);
        markPage();
        button.click();
        waitForEnd(STEP_END_SELECTOR);
        return result();
    }

    LoginResult postPasswordFromChooser(String username, String password) {
        markPage();
        page.locator(CHOOSER).evaluate("(form, values) => {"
                + " const copy = document.createElement('form');"
                + " copy.method = 'post';"
                + " copy.action = form.action;"
                + " for (const [name, value] of Object.entries(values)) {"
                + "   const input = document.createElement('input');"
                + "   input.name = name; input.value = value; copy.appendChild(input);"
                + " }"
                + " document.body.appendChild(copy);"
                + " copy.submit();"
                + " }", Map.of("username", username, "password", password));
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    LoginResult postPasskeyForm(String realm, String clientId, Map<String, String> fields) {
        open(realm, clientId);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return postPasskeyFormOfThisPage(fields);
    }

    LoginResult postPasskeyFormOfThisPage(Map<String, String> fields) {
        markPage();
        page.evaluate("values => {"
                + " let form = document.querySelector('form#webauth');"
                + " if (form === null) {"
                + "   form = document.createElement('form');"
                + "   form.method = 'post';"
                + "   form.action = document.querySelector('form#kc-form-login').action;"
                + "   document.body.appendChild(form);"
                + " }"
                + " for (const name of ['clientDataJSON', 'authenticatorData', 'signature', 'credentialId',"
                + "     'userHandle', 'error']) {"
                + "   let input = form.querySelector('input[name=' + name + ']');"
                + "   if (input === null) {"
                + "     input = document.createElement('input');"
                + "     input.type = 'hidden'; input.name = name; form.appendChild(input);"
                + "   }"
                + "   input.value = values[name] || '';"
                + " }"
                + " form.submit();"
                + " }", fields);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    LoginResult postChoiceFromLoginForm(String value) {
        markPage();
        page.locator(LOGIN_FORM).evaluate("(form, value) => {"
                + " const input = document.createElement('input');"
                + " input.name = 'cross-realm-choice'; input.value = value;"
                + " form.appendChild(input);"
                + " form.submit();"
                + " }", value);
        waitForEnd(LOGIN_FORM + ", " + STEP_END_SELECTOR);
        return result();
    }

    private static String text(Locator locator) {
        return locator.count() == 0 ? "" : locator.first().innerText().strip().replaceAll("\\s+", " ");
    }

    String url() {
        return page.url();
    }

    IdToken exchange(String realm, String clientId, String code) throws IOException, InterruptedException {
        return exchangeTokens(realm, clientId, code).idToken();
    }

    Tokens exchangeTokens(String realm, String clientId, String code) throws IOException, InterruptedException {
        String body = Map.of("grant_type", "authorization_code",
                        "code", code,
                        "client_id", clientId,
                        "redirect_uri", REDIRECT_URI)
                .entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(KeycloakEnvironment.realmUrl(realm) + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AssertionError("The token endpoint answered " + response.statusCode() + ": " + response.body());
        }
        Map<String, Object> answer = JSON.readValue(response.body(), new TypeReference<Map<String, Object>>() { });
        String rawIdToken = (String) answer.get("id_token");
        return new Tokens(claimsOf(rawIdToken), claimsOf((String) answer.get("access_token")), rawIdToken);
    }

    private static IdToken claimsOf(String jwt) throws IOException {
        String payload = jwt.split("\\.", -1)[1];
        byte[] json = Base64.getUrlDecoder().decode(payload);
        return new IdToken(JSON.readValue(json, new TypeReference<Map<String, Object>>() { }));
    }

    @Override
    public void close() {
        context.close();
        try {
            owner.close();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void open(String realm, String clientId, String extraQuery) {
        page.navigate(KeycloakEnvironment.realmUrl(realm) + "/protocol/openid-connect/auth"
                + "?response_type=code&scope=openid&state=test"
                + "&client_id=" + encode(clientId)
                + "&redirect_uri=" + encode(REDIRECT_URI)
                + extraQuery);
    }

    private void waitForEnd(String selector) {
        page.waitForFunction("([redirectUri, selector]) => window.stale !== true"
                + " && (location.href.startsWith(redirectUri) || document.querySelector(selector) !== null)",
                List.of(REDIRECT_URI, selector));
    }

    private void markPage() {
        page.evaluate("window.stale = true");
    }

    private LoginResult result() {
        if (page.url().startsWith(REDIRECT_URI)) {
            Object code = page.evaluate("new URL(location.href).searchParams.get('code')");
            Object redirectError = page.evaluate("new URL(location.href).searchParams.get('error')");
            if (code == null && redirectError != null) {
                return new LoginResult(null, false, false, (String) redirectError);
            }
            if (code == null) {
                throw new AssertionError("The redirect to the client has no code: " + page.url());
            }
            return new LoginResult((String) code, false, false, "");
        }
        var error = page.locator(MESSAGE_SELECTOR);
        String text = error.count() == 0 ? "" : error.first().innerText().strip().replaceAll("\\s+", " ");
        boolean loginForm = page.locator(LOGIN_FORM).count() > 0;
        return new LoginResult(null, loginForm, page.locator(CHOOSER).count() > 0, text);
    }

    String loginFormShape() {
        return (String) page.locator(LOGIN_FORM).evaluate("form => {"
                + " const copy = form.cloneNode(true);"
                + " copy.removeAttribute('action');"
                + " copy.querySelectorAll('[value]').forEach(element => element.removeAttribute('value'));"
                + " return copy.outerHTML.replace(/\\s+/g, ' ');"
                + " }");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static final class ClientApp {

        static final int PORT;

        static {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
                server.createContext("/", exchange -> {
                    exchange.getResponseHeaders().add("Content-Type", "text/html");
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
                server.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                PORT = server.getAddress().getPort();
            } catch (IOException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private ClientApp() {
        }
    }

    private static final class Chromium {

        private static final List<Playwright> ALL = new CopyOnWriteArrayList<>();
        private static final ThreadLocal<com.microsoft.playwright.Browser> LOCAL = ThreadLocal.withInitial(() -> {
            Playwright playwright = Playwright.create();
            ALL.add(playwright);
            return playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(!HEADED));
        });

        static {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> ALL.forEach(Playwright::close)));
        }

        private Chromium() {
        }

        static com.microsoft.playwright.Browser get() {
            return LOCAL.get();
        }
    }
}
