# keycloak-cross-realm-login

A Keycloak extension for a deployment with one realm for each tenant.

A user logs in on one shared page with a password or a passkey. The extension checks the credential against the realms that hold users, and only then tells the client which realm the user belongs to.

No endpoint answers which realm a username belongs to before the login succeeds.

## How it works

The *entry realm* is the realm that every user logs in to first. It stores no user and no credential.
A *home realm* stores users and their credentials. There is usually one for each tenant.

1. The user logs in at the entry realm with a password or a passkey.
2. The extension checks the credential against the home realms.
3. The token of the entry realm names the home realm.
4. The client starts a login at the home realm. The home realm uses the entry realm as an identity provider and shows no login page. It can still ask for its own second factor.
5. The home realm removes the session of the entry realm.

The client remembers the home realm and goes there first when it comes back. See "Coming back to a client".

The login at the entry realm follows the rules of the home realm.

- When the password matches users in several home realms, the page asks which realm to use.
- The brute force protection of the home realm applies.
- The password is rehashed by the password policy of the home realm.
- A failed login writes an event in the home realm.

See [Concepts](docs/concepts.md) for the terms, and [Decisions](docs/decisions.md) for the design choices.

See the [Setup guide](docs/setup.md) to set up the realms. It comes with example realm files.

Staff who must enter several home realms use the standard identity brokering of Keycloak. See [Staff who enter several home realms](docs/setup.md#staff-who-enter-several-home-realms).

The extension is made for a server where one operator manages every realm and its users.
See [Security](docs/security.md) for the security model and its limits.

## Status

There is no release yet. The [open issues](https://github.com/exoego/keycloak-cross-realm-login/issues) show what is planned.

## Add the jar to a Keycloak image

A release publishes the jar to Maven Central.
This Dockerfile downloads it into the `providers` directory and runs `kc.sh build`.
Replace `<version>` with the version of the release.

```dockerfile
FROM quay.io/keycloak/keycloak:26.8.2 AS builder
ADD --chown=keycloak:keycloak --chmod=644 \
    https://repo1.maven.org/maven2/net/exoego/keycloak-cross-realm-login/<version>/keycloak-cross-realm-login-<version>.jar \
    /opt/keycloak/providers/
RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=builder /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
```

Set the build options of your server, such as `KC_DB`, in the first stage before `kc.sh build`.
See the [Keycloak container guide](https://www.keycloak.org/server/containers) for more.

## Home realm in the token

The proxy user has two read-only attributes.

| Attribute | Value | Suggested claim |
|---|---|---|
| `home_realm` | The name of the home realm. | `home_realm` |
| `home_realm_display_name` | The display name of the home realm. A `${key}` display name is not resolved to the localized text. The attribute is missing when the home realm has no display name. | `home_realm_display_name` |

Add a standard "User Attribute" mapper to the client of the entry realm for each attribute.
Set "User Attribute" to the attribute name, "Token Claim Name" to the claim name, and "Claim JSON Type" to `String`.
Turn on "Add to ID token".

The entry realm needs no user profile setting.
The mapper reads the attributes even when the user profile does not declare them.

The token of the entry realm carries no roles and no groups of the home realm.
It only proves who logged in and names the home realm.

## Link in the home realm

The home realm uses the entry realm as an identity provider of type OpenID Connect, not OAuth v2 or SAML, because the extension reads the session ID only from that type.
Its first broker login flow must have only the authenticator "Cross Realm Link", set to Required.

1. In the entry realm, add a confidential client.
   Set its redirect URI to the broker endpoint of the home realm, `/realms/<home realm>/broker/<alias>/endpoint`.
2. In the home realm, add an OpenID Connect identity provider with the endpoints of the entry realm and the client of step 1.
3. In the home realm, copy the flow "first broker login" and remove all its steps.
   Add the step "Cross Realm Link" and set it to Required.
4. Set this flow as "First login flow override" of the identity provider.

The authenticator reads the subject of the token of the entry realm.
It links the identity only when the subject names an enabled user of this home realm that is not locked out.
Any other login ends on an error page.
It creates no user and never asks to link an account.

Set "Post login flow" of the identity provider to a flow that starts with the authenticator "Cross Realm Session Cleanup", set to Required.
It removes the session of the entry realm in each broker login through this identity provider, before the home realm finishes the login.
It also removes the offline session with the same ID.
It removes sessions only when the subject names a user of this home realm.
It refuses the login when the identity from the entry realm names another user than the one being logged in, for example after a user linked another identity from the account console.
It refuses the login when the ID token of the identity provider is not signed by the realm that owns the user storage of the subject.
The session of the entry realm stays in these cases.

- The home realm refuses the login before the post login flow, for example in the first broker login flow.
- A user links the identity provider from the account console.
- The home realm already has a session, so it does not ask the entry realm.

The home realm can still stop the login after this authenticator, for example at its second factor, at a required action, or at the consent page.
The session of the entry realm is already gone then.

Two logins at the same moment in one browser can share the session of the entry realm.
The first one removes it, so the second one can end on an error page or on the login page of the entry realm.

Keep the SSO session lifetime of the entry realm short as a second line of defense.

Both authenticators also read whether the person used a password or a passkey at the entry realm.
After a password, the home realm resets the password failures of the user when the login ends, as after a direct login with a password.
After a passkey alone, nothing resets.
After a password, the home realm also checks the expiry of the password policy, so an expired password asks for a new one in the second step.
A later login skips the first broker login flow, so then only the post login flow resets the failures.

## Coming back to a client

The home realm removes the session of the entry realm.
So a second client, or the same client after its tokens are gone, finds no session at the entry realm.
It would show the login page again, although the home realm still has a session.
The client avoids this when it remembers the home realm and asks the home realm first.
Keycloak needs no extra code for this.

1. First login.
   The client has no stored home realm.
   It starts at the entry realm and reads the claim `home_realm` from the ID token.
   It stores the name and starts a login at the home realm with `kc_idp_hint=<alias>`, the alias of the entry realm identity provider.
2. Coming back.
   The client has a stored home realm.
   It sends the authorization request to that home realm with `prompt=none`.
   With a live session of the home realm, it gets a code and no page.
   With no session, Keycloak redirects to the redirect URI with `error=login_required`.
   The client then starts again at the entry realm, as in step 1.
3. Logout.
   The client logs out at the home realm and forgets the stored name.
   It uses the end session endpoint with `id_token_hint`.
   The home realm then has no session, and the entry realm has none either.

```
# 1. First login, at the entry realm
https://<host>/realms/<entry realm>/protocol/openid-connect/auth?client_id=<entry client>&response_type=code&scope=openid&redirect_uri=<redirect uri>

# 1. Then at the home realm, after the claim home_realm is read
https://<host>/realms/<home realm>/protocol/openid-connect/auth?client_id=<home client>&response_type=code&scope=openid&redirect_uri=<redirect uri>&kc_idp_hint=<alias>

# 2. Coming back
https://<host>/realms/<home realm>/protocol/openid-connect/auth?client_id=<home client>&response_type=code&scope=openid&redirect_uri=<redirect uri>&prompt=none

# 3. Logout
https://<host>/realms/<home realm>/protocol/openid-connect/logout?id_token_hint=<id token>
```

The stored name is only a hint.
It grants nothing.
A name of another home realm finds no session there, so the client falls back to the entry realm.
A name that is no realm, or a realm that does not know the client, ends on an error page of Keycloak and never comes back to the client.
So store the name where only the client can write it, and store only a name from a token of the entry realm.

Single sign-on works only between clients that share the stored name.
They can share it with a cookie of a shared parent domain, or with the storage of one origin.

The stored name shows the tenant of the person to anyone who can read that storage of the browser.

The client asks with `prompt=none` first and not with a plain request with `kc_idp_hint`.
Without a session of the home realm, the plain request shows the login page of the entry realm.
A person who then logs in as a user of another home realm ends on an error page of the stored home realm.
With `prompt=none`, a request with no session never shows a page.
It answers `login_required`, with or without `kc_idp_hint`.

## Second factor in the home realm

The entry realm checks one credential.
The home realm asks for its own second factor in the post login flow of the identity provider, with the standard steps of Keycloak.
The browser flow of the home realm does not continue after the entry realm returns, so a second factor there is not asked.
The token of the entry realm is issued before the second factor of the home realm.
It does not show that the second factor passed.

Add a conditional subflow after "Cross Realm Session Cleanup" in the post login flow.
Put "Condition - user configured" and "OTP Form" inside the subflow.

| Step | Requirement |
|---|---|
| Cross Realm Session Cleanup | Required |
| Subflow | Conditional |
| Condition - user configured | Required |
| OTP Form | Required |

A user with an OTP then sees the OTP page of the home realm after the login page of the entry realm.
A user without one sees no extra page and is not asked to set one up.
A wrong code counts as a failure in the home realm.
It writes the event `IDENTITY_PROVIDER_POST_LOGIN_ERROR` there, not `LOGIN_ERROR`.
The password failures reset only after the right code.

The step "Cross Realm Session Cleanup" stops the login when the browser flow of the home realm has a second factor step and the post login flow has none.
A second factor step is an OTP, WebAuthn two-factor, or recovery code step that is not disabled, at any depth of the flow.
The step has the setting "Require a second factor step", which is on by default.
Turn it off for a realm that wants a second factor only in its browser flow.

The table covers an OTP only.
Other second factors, such as a security key or recovery codes, need their own steps, and nothing tests them.

The default browser flow of a new realm skips the second factor after a passkey.
To do the same here, add "Condition - credential" to the subflow, set to Required.
Set its credentials to `webauthn-passwordless` and turn "Included" off.
Without this step, a passkey login is asked for the code too, and the right code resets the password failures.

## Passkeys

The entry realm and the home realms must share the relying party ID.
The default is the host name, so all realms must be served from one host name.

The passwordless policy of the entry realm turns the passkey button on.
The entry realm accepts a passkey of a home realm only when that home realm offers passkeys.
It does when the passkey switch of its passwordless policy is on, or when its browser flow has an enabled step "WebAuthn Passwordless Authenticator", also inside subflows.
A browser flow override of a client is not read, because the entry realm does not know the client of the home realm at that time.
The home realm decides the checks.
It uses its own relying party ID, its own extra origins, and its own lockout.
It checks user verification when its own policy or the policy of the entry realm requires it.

A failed passkey does not count as a failed login for the brute force protection.
It writes an event in the home realm.

Keycloak names a passkey by the username.
A person with the same username in two home realms sees two entries that look the same in the browser.

The extension ships the login theme `cross-realm-passkey`.
It names a passkey `<username> @ <realm label>`, for example `taro @ Clinic A`.
The label is the display name of the home realm, or the realm name when the display name is empty.
The realm chooser page shows the same label.

To turn it on, set "Login theme" to `cross-realm-passkey` in the realm settings of the home realm.
A home realm with its own login theme sets `parent=cross-realm-passkey` in the `theme.properties` of that theme.
The theme extends `keycloak.v2`, so the own theme gets the pages of `keycloak.v2` through it.
A theme built on the classic `keycloak` theme cannot use it, because a theme has one parent.
Such a theme copies the line of `webauthn-register.ftl` that sets `username`.

The name is set when the passkey is registered.
It changes only passkeys registered from then on.

## Password reset

The standard reset of the entry realm finds nobody, because the entry realm stores no user.
The step "Cross Realm Reset Email" sends the reset mail of each home realm instead.

1. In the entry realm, copy the flow "reset credentials" and remove all its steps.
   Add the step "Cross Realm Reset Email" and set it to Required.
2. Bind this flow as the "Reset credentials flow" of the entry realm.
3. Turn on "Forgot password" in the realm settings of the entry realm, and in each home realm that wants it.
4. Set the email server in each home realm.

The user opens "Forgot Password?" on the shared page and enters a username or an email.

- Each home realm with a user of that username or email sends one mail.
  The mail is the standard reset mail of that home realm.
  It uses the email server, the email theme, and the realm name of that home realm.
- The link opens the home realm.
  The home realm runs its own reset flow, so its own steps apply.
- The password changes only after the user enters a new one.
  Until then, the old password works at the entry realm.
- A link expires after the lifespan that the home realm sets for the reset action.
  An unused link changes nothing.

A home realm sends a mail only when all of these hold.

- "Forgot password" is on in the home realm.
- The user is enabled.
- The user has an email, and the email is verified.

The page always answers with the standard "email sent" message.
It is the same for an unknown identifier, an unverified email, a disabled user, a failed mail, and several mails.
An empty username shows the standard error of Keycloak, which reveals nothing.
The home realm writes the event `SEND_RESET_PASSWORD` for each mail, with the detail `entry_realm`.
It writes nothing for a user who gets no mail.
A failed mail writes the error variant and does not stop the mails of the other home realms.

The mails are sent while the request waits.
The answer takes longer when more mails are sent., so the time can show that a mail went out.
Nothing limits how often a person can ask, as with the standard reset of each home realm.
A user with no password gets the mail too, when the home realm allows the reset.

After the reset, the user ends in the home realm and not at the client they came from.

## Users with no password or passkey

A user with no password or passkey in Keycloak cannot log in at the entry realm.
Such a user logs in through an external identity provider of the home realm.
The login must start at the home realm.
The entry realm answers as for an unknown identifier.

## Configuration

The extension has its own SPI, `cross-realm-login`, with one provider, `default`.
It has two settings.

| Setting | Meaning |
|---|---|
| `excluded-realm-ids` | IDs of realms that are never searched, separated by commas. Blank entries are ignored. |
| `max-candidates` | The most candidates that one identifier can have. The default is 10. |

The lookup searches every enabled realm.
It skips the `master` realm, the entry realm, and the realms of `excluded-realm-ids`.

```sh
--spi-cross-realm-login--default--excluded-realm-ids=5f0c3a52-8b1e-4d2a-9c47-2e6d1b0a7f31,9a1d7c3e-4b62-4f0a-8e15-6c2b9d0f3a74
KC_SPI_CROSS_REALM_LOGIN__DEFAULT__EXCLUDED_REALM_IDS=5f0c3a52-8b1e-4d2a-9c47-2e6d1b0a7f31,9a1d7c3e-4b62-4f0a-8e15-6c2b9d0f3a74
```

The setting takes IDs and not names, because the ID stays when a realm is renamed.

An entry that is the ID of no realm is ignored.
Keycloak logs one warning for it at startup, after the realm import.
The warning names the entry and prints no realm ID.
A character of the entry that cannot be seen is printed as its code point, such as `<U+200B>`.
The server starts as usual.
The check runs only at startup.
The commands `import`, `export`, and `bootstrap-admin` of `kc.sh` start Keycloak too, so they log the same warning.
A realm that is created later with that ID is excluded from then on.
The warning of the earlier start stays in the log, and the next start with the realm present has none.

One identifier can have candidates in several realms.
When it has more candidates than `max-candidates`, the login fails.
No password is checked, and no home realm counts a failure.
The page is the same as for a wrong password.
Keycloak logs a warning with the number of candidates.
The warning names no realm and no identifier.
The reset of the password sends no mail then.
A value that is not a whole number of 1 or more stops Keycloak from starting.

```sh
--spi-cross-realm-login--default--max-candidates=10
KC_SPI_CROSS_REALM_LOGIN__DEFAULT__MAX_CANDIDATES=10
```

The lookup reads the Keycloak database. A user of a user federation, for example LDAP, is a candidate once Keycloak imported it. See [Users of a user federation](docs/security.md#users-of-a-user-federation) for the limits.

## Supported versions

| Item | Version |
|---|---|
| Keycloak | 26.8 |
| Java | 21 |
| Database | PostgreSQL |

The extension uses internal APIs of Keycloak. A new minor version of Keycloak can break it.

The tests run only with PostgreSQL. The other databases of Keycloak may work, and nothing tests them.

## Testing

The test of the passkey chooser of Chrome is off by default. Run it with `./gradlew integrationTest -Pchooser`. On macOS the terminal app needs the accessibility permission to control Chrome through System Events, and on Linux it needs a display, a D-Bus session, and AT-SPI with its Python bindings (`xvfb dbus-x11 at-spi2-core python3-gi gir1.2-atspi-2.0`). Run Gradle under `xvfb-run dbus-run-session --`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Security

See [SECURITY.md](SECURITY.md) for how to report a vulnerability.

## License

[Apache License 2.0](LICENSE)
