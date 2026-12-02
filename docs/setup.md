# Setup guide

This guide sets up one entry realm and several home realms.
Every step says why it is needed.
The terms are defined in [Concepts](concepts.md). The design choices are in [Decisions](decisions.md). How the extension behaves is in the [README](../README.md).

The realm files in [docs/example](example) set up everything below.
A test imports these very files and logs in through both steps, so the example works with the code of this repository.

## The two steps

```mermaid
sequenceDiagram
    actor U as User
    participant C as Client
    participant E as Entry realm
    participant H as Home realm
    U->>C: Open the application
    C->>E: Authorization request (first step)
    E->>U: Shared login page
    U->>E: Identifier and password, or a passkey
    E->>H: Check the credential against the home realms
    E->>C: Code, then ID token with the claim home_realm
    C->>H: Authorization request with kc_idp_hint (second step)
    H->>E: Authorization request as identity provider
    E->>H: Code, with no page because the entry session exists
    H->>E: Token request with the client secret
    H->>H: Link the user and remove the entry session
    H->>C: Code, then tokens of the home realm
```

The client only has to do three things.

1. Log in at the entry realm and read the claim `home_realm` from the ID token.
2. Start a login at that realm with `kc_idp_hint=entry`. `entry` is the alias of the identity provider.
3. Use the tokens of the home realm. The tokens of the entry realm only name the home realm.

See "Coming back to a client" in the [README](../README.md#coming-back-to-a-client) for what the client does on later visits and at logout.

## What the realms need

| Realm | What it needs |
|---|---|
| Entry realm | The user storage, a browser flow, a passkey policy, no required actions, a short SSO session, a client for the application, and a confidential client for each home realm. |
| Each home realm | An identity provider that points to the entry realm, two flows, brute force detection, a user profile with a username pattern, and a client for the application. |

The extension searches every enabled realm for the identifier.
It skips `master`, the entry realm, and the realms in the server setting `excluded-realm-ids`.
So every other realm on the server is a home realm.
See "Which realms the entry realm searches" in [Decisions](decisions.md#which-realms-the-entry-realm-searches).

The operator of the server manages every realm and the users of every realm.
Give nobody else the right to manage users in a home realm.
Someone with that right can guess the passwords of users in other realms. See [Security](security.md#who-this-is-for).

A home realm can have a user federation, for example LDAP.
Set it up like this.

- Turn on "Import Users" and the periodic sync. Only an imported user is found.
- Set a short connection timeout and a short read timeout.
- Keep the bind password out of the vault.
- Avoid an identifier that is also in another realm.

See [Users of a user federation](security.md#users-of-a-user-federation) for the reasons.

Install the jar in the `providers` directory of Keycloak, and let Keycloak build again.
The README shows [how to add the jar to a Keycloak image](../README.md#add-the-jar-to-a-keycloak-image).
The provider IDs below come from this jar.

## Entry realm

The file is [example-entry-realm.json](example/example-entry-realm.json).

Treat the administrators of this realm like the administrators of `master`.
They can log in as any home user. See [Security](security.md#administrators-of-the-entry-realm).

### User storage

Add the user storage `cross-realm-users`.
It shows the users of the home realms as proxy users in the entry realm and stores nothing.
In the admin console, open "User federation" and add the provider "cross-realm-users".

Its cache policy must be `NO_CACHE`.
Keycloak caches a proxy user with no lifespan under the cache policy `DEFAULT`.
Then a renamed home realm, a new display name, or a disabled home user stays in the cache.

The extension does not let this go wrong.

- A missing policy or `DEFAULT` is stored as `NO_CACHE`. The admin console sends `DEFAULT`, so it ends up with `NO_CACHE` too.
- Any other policy is rejected, on create and on update, with "The user storage works only with the cache policy NO_CACHE."

The example file sets `NO_CACHE` anyway, so the file shows the setting.

Without this component, the login ends on the error page "Unexpected error when handling authentication request to identity provider." The log of Keycloak has an ERROR line that names the realm.

### Search finds nobody on purpose

The user storage finds a user by ID only.
A search by username or email in the entry realm finds nobody, also in the admin console.
This is on purpose.
The entry realm must not tell which usernames exist in the home realms.
An empty list does not mean that the setup is broken.

### Browser flow

Make a flow with these steps and bind it as the browser flow of the realm.

| Step | Requirement |
|---|---|
| Cookie (`auth-cookie`) | Alternative |
| Cross Realm Password Form (`cross-realm-password`) | Alternative |

The step "Cross Realm Password Form" checks a password and also a passkey.
There is no separate passkey step in the entry realm.
It replaces the standard username and password form.
The cookie step lets a person with an entry session through, with no page.
The second step needs this, because the home realm sends the browser to the entry realm and expects no page.

### Passkeys

The passkey button of the shared page needs the passkey switch in the passwordless policy of the entry realm.
In the example file it is `webAuthnPolicyPasswordlessPasskeysEnabled`.
The file also sets the mediation to `none`, so that the page shows a button and does not wait for the autofill of the browser.

A home realm accepts a passkey at the entry realm only when it offers passkeys, and all realms must share the relying party ID.
The example turns the passkey switch on in each home realm.
See "Passkeys" in the [README](../README.md#passkeys) for the exact rules.

### Required actions

The example file lists one required action, `VERIFY_PROFILE`, and turns it off.
Keycloak adds `delete_account` itself, also turned off.
No required action is on, and none is a default action.

Why none is on.

- A proxy user is read-only. An action that adds a credential, such as an OTP or a passkey, cannot work. A request for such an action ends on an error page.
- `VERIFY_PROFILE` needs a complete profile. A proxy user shows the name that the home user has. The default user profile of the entry realm requires an email and a name. A home user without them gets the page "Update Account Information", and saving the page fails with a server error, because the proxy user cannot be changed. A user with a complete profile logs in either way.

A list of required actions in a realm import replaces the default list of Keycloak.
So an imported entry realm has no action that adds a credential.

A realm that was created another way, for example in the admin console, has the default list.
It turns on `UPDATE_PROFILE`, `VERIFY_EMAIL`, `CONFIGURE_TOTP`, `UPDATE_PASSWORD`, `webauthn-register`, `webauthn-register-passwordless`, `VERIFY_PROFILE` and others.
Open "Authentication", then "Required actions", and turn off every action.
Leave "Set as default action" off for all of them.

### SSO session lifetime

The example sets "SSO Session Idle" to 5 minutes and "SSO Session Max" to 10 minutes.
The second step removes the entry session.
When the second step never runs, for example because the person closes the browser, the entry session stays until it expires.
A short lifetime limits that time.
See the second line of defense in "Link in the home realm" in the [README](../README.md#link-in-the-home-realm).

### Password hash policy

Use the same "Hashing Algorithm" and "Hashing Iterations" in the password policy of the entry realm and of every home realm.
A realm without these two policies uses the default of Keycloak. So realms that all leave them out already match, as in the example.
The entry realm hashes a dummy password for an unknown identifier, and a home realm hashes the real password of a known one.
When the costs differ, the time of the answer tells a caller that an identifier exists.
See [Security](security.md#timing).

### Client of the application

Add a public client, `example-app` in the example.
Set its valid redirect URI to the redirect URI of the application.

Identify a person by the claims `sub` and `home_realm` together, and not by the username or the email. See [Security](security.md#claims-of-the-entry-token).

Add two mappers of the type "User Attribute".

| Name | User Attribute | Token Claim Name |
|---|---|---|
| `home_realm` | `home_realm` | `home_realm` |
| `home_realm_display_name` | `home_realm_display_name` | `home_realm_display_name` |

Set "Claim JSON Type" to `String` and turn on "Add to ID token" in both.
The entry realm needs no user profile setting for these attributes.
See "Home realm in the token" in the [README](../README.md#home-realm-in-the-token).

The client must exist in the home realms too, because the second step logs in there.

### Client for each home realm

Add one confidential client for each home realm, `clinic-a-broker` and `clinic-b-broker` in the example.
The home realm logs in at the entry realm with this client.

- Set the valid redirect URI to `<Keycloak URL>/realms/<home realm>/broker/<alias>/endpoint`. The alias is `entry` in the example.
- Turn off direct access grants and service accounts.
- The client secret in the example file is a placeholder, `replace-with-a-secret-for-clinic-a`. Replace it with a long random secret before you use the files for anything but a trial. Use the same secret in the identity provider of the home realm.

A client for each home realm keeps the redirect URIs apart, and a leaked secret opens only one home realm.

## Home realm

The files are [example-clinic-a-realm.json](example/example-clinic-a-realm.json) and [example-clinic-b-realm.json](example/example-clinic-b-realm.json).

### Identity provider

Add an identity provider of the type OpenID Connect v1.0 with the alias `entry`.
Do not use OAuth v2 or SAML.
The extension reads the session ID of the entry realm only from the OpenID Connect type.
With another type, the login ends on the error page "Unexpected error", and the log says that the provider is not the entry realm or not of type OpenID Connect.

The provider needs three URLs of the entry realm.

| Setting | Reached by | Example |
|---|---|---|
| Authorization URL | The browser | `http://localhost:8080/realms/example-entry/protocol/openid-connect/auth` |
| Token URL | The server of the home realm | `http://localhost:8080/realms/example-entry/protocol/openid-connect/token` |
| JWKS URL | The server of the home realm | `http://localhost:8080/realms/example-entry/protocol/openid-connect/certs` |

The files use `http://localhost:8080` for all three.
When Keycloak runs elsewhere, change the host in these three places and in the redirect URIs of the confidential clients.
When the browser and the server reach Keycloak by different names, use the name of the browser in the first one and the name of the server in the other two.

Set the rest as in the example.

- "Client authentication" is "Client secret sent as post", with the client ID and the secret of the confidential client.
- "Use JWKS URL" and "Validate Signatures" are on.
- "Scopes" is `openid`.

A wrong redirect URI ends on the error page of the entry realm, "We are sorry...".
A wrong secret ends on the error page of the home realm, and the log has the line "Unexpected response from token endpoint" with status 401.

### First broker login flow

Copy the flow "first broker login", remove all its steps, and add the step "Cross Realm Link" (`cross-realm-link`) as Required.
Set this flow as "First login flow override" of the identity provider.
The example calls it `cross-realm-link-flow`.

The step links the identity only when the subject names an enabled user of this home realm that is not locked out.
It creates no user and asks nothing.
The standard flow "first broker login" does not follow these rules.
It asks the person on the page "Account already exists" and can link an account in ways that the extension does not check.
So the provider must not use it.
The flow refuses a login when the ID token is not signed by the entry realm, so another identity provider cannot use it to log in as a user. See [Security](security.md#what-the-home-realm-trusts).

### Post broker login flow

Make a flow with one step, "Cross Realm Session Cleanup" (`cross-realm-session-cleanup`), as Required.
Set it as "Post login flow" of the identity provider.
The example calls it `cross-realm-cleanup-flow`.

This step removes the entry session.
Without it, the login works, but the entry session stays until it expires.
A later request at the entry realm then logs the same person in with no page.
The step stops the login when the browser flow of the home realm has a second factor step and this flow has none.
The setting "Require a second factor step" of the step turns this check off.
A second factor of the home realm also belongs in this flow. See "Second factor in the home realm" in the [README](../README.md#second-factor-in-the-home-realm).

### Login theme

Set "Login theme" to `cross-realm-passkey` in the realm settings.
The example does this.
A passkey is then named `<username> @ <realm label>`, so a person sees which home realm a passkey belongs to. See "Passkeys" in the [README](../README.md#passkeys).

### Brute force detection

Turn on "Brute force detection" in the realm settings, with a temporary lockout.
The example sets 5 failures and no permanent lockout.
A failed login at the entry realm counts as a failed login in the home realm, so its lockout applies.
With brute force detection off, no failure is counted and nothing locks a user out of the shared page.
A temporary lockout is safer than a permanent one. See "How much one failed login can do across realms" in [Decisions](decisions.md#how-much-one-failed-login-can-do-across-realms).

### Username pattern

Identifiers on the shared page must not collide across realms.
An email address does not collide.
A user without an email address gets a username of the form `<name>@<organization>`.

Add a `pattern` validator to the attribute `username` in the user profile of each home realm.
In the admin console, open "Realm settings", "User profile", and the attribute `username`.
In the JSON editor it looks like this.

```json
"validations": {
  "pattern": { "pattern": "^[^@]+@clinic-a$" }
}
```

The organization part must differ between the realms.
When two realms accept the same username, one identifier has two candidates.
Each candidate is checked, and a wrong password counts a failure in every candidate realm.
When the password matches in both, the person must choose a realm.
So a clash costs failed logins and one more page. The server setting `max-candidates` limits the number of candidates of one identifier, 10 by default. See "How much one failed login can do across realms" in [Decisions](decisions.md#how-much-one-failed-login-can-do-across-realms).

Keep these points in mind.

- The validator checks every username of the realm, also of users who have an email. So all users in the example have a username of this form.
- A new user with a username of the wrong form is rejected. The admin API answers with status 400.
- The validator needs the whole value to match. `^` and `$` are allowed, but not needed.
- The example file holds the whole user profile, because the file sets the user profile as one JSON string. It keeps the default attributes. It adds the pattern and does not require an email.

A user without an email needs one more setting.
The default user profile requires an email for the role `user`.
Then a home user without an email gets the page "Update Account Information" in the second step, although the first step passed.
The example does not require an email.

### Users, email login, and passkeys

- Turn on "Login with email" in the realm settings, so that a person can type an email address at the entry realm. The example sets it, and no duplicate emails.
- A passkey is accepted at the entry realm only when the home realm offers passkeys. The example turns the passkey switch of the passwordless policy on.
- A user can register a passkey with the standard required action `webauthn-register-passwordless` of the home realm.

### Client of the application

Add a public client with the same client ID as in the entry realm, `example-app`, and the same redirect URI.

## Staff who enter several home realms

Some people must enter several home realms, for example the operator.
The standard identity brokering of Keycloak does this next to the extension.
The extension adds no code for it.

1. Make a *staff realm*. It holds the staff users and their credentials. An external identity provider can play this part.
2. Pick one of the two choices below for the staff realm.
3. In the staff realm, add a confidential client for each home realm, or one client with the redirect URI of each home realm. The redirect URI is `<home realm URL>/broker/<alias>/endpoint`.
4. In each home realm, add a second identity provider of the type OpenID Connect v1.0 that points at the staff realm. Give it its own alias, for example `staff`. It is separate from the provider `entry`.
5. Set the standard flow "first broker login" as the first login flow of the staff provider. It needs no step of this extension. It needs no post login flow of this extension either.
6. Set up the client of the application in the home realm as usual.

A staff user starts the login at the home realm and adds `kc_idp_hint=staff` to the authorization request.
The staff alias is the value.
The entry login page does not know this path.
So the client must offer the way in, for example with a link for staff.

The session of the staff realm stays in the browser.
One login reaches every home realm.
The second home realm shows no login page.

The first login of a staff user creates a user in the home realm, linked to the staff user.
The user keeps the username of the staff user.
The home realm applies its own user profile to the new user.
A staff user without an email, a first name, or a last name can get the page "Update Account Information" in the home realm.
The new user has no password, so it cannot log in at the entry realm.

### Choice 1: the staff realm is excluded

Put the staff realm in `excluded-realm-ids`. See [Configuration](../README.md#configuration).
The entry realm never searches it.

- It is not a tenant. It has no client of the application, so a login at the entry realm that names it leads nowhere.
- The entry page never checks a staff password. A wrong password typed there counts no failure in the staff realm.
- The users that staff logins created in the home realms are candidates for their username, but they have no password. A staff login at the entry realm is rejected, and the test shows it.

The second factor of staff is asked in the staff realm.
The check of "Cross Realm Session Cleanup" for a missing second factor lives in the cleanup step, so it does not run for the staff provider.

### Choice 2: the entry realm searches the staff realm

Do not put the staff realm in `excluded-realm-ids`.
The entry realm then treats it like any home realm.

1. Set up the staff realm as a home realm. It has the identity provider `entry`, the first login flow with "Cross Realm Link", and the post login flow with "Cross Realm Session Cleanup" and the second factor subflow.
2. Set up the staff realm also as the provider `staff` of the other home realms, as in the steps above.

Staff log in on the entry page like everyone else.
They land in the staff realm.
Then they enter a home realm through the provider `staff` with no second login page, because the staff realm has a session.
The client still must let staff pick the home realm and send `kc_idp_hint=staff`.
The entry page alone does not lead from the staff realm to another home realm.

The users that staff logins created in the home realms count for `max-candidates`.
They have no password, but the lookup still finds them by their username.
The staff user in the staff realm counts too.
With `max-candidates` of 5, a staff user can enter 4 home realms and still log in at the entry realm.
After 6 home realms the identifier has 7 candidates, and the login fails like a wrong password.
The tests show both.

The way around it has two parts.

- In the provider `staff` of each home realm, add the mapper "Username Template Importer" with a template like `staff.${CLAIM.preferred_username}`. The created user gets another username, so the staff username finds only the staff realm.
- Keep "Trust Email" off in the provider `staff`. The created user then has an unverified email, so an email login at the entry realm does not find it.

The tests show that a staff user with this setup still logs in at the entry realm after entering more home realms than `max-candidates`.
The login by username works, and so does the login by email.
A setup with "Trust Email" on is not tested.

A wrong password typed for the staff identifier counts a failure for the staff user in the staff realm.
It counts no failure for the users that the staff login created in the home realms.
The test checks one home realm.

### Which one to pick

- Pick choice 1 when the login page of the staff realm must not be reachable from the entry page. An example is a staff realm limited to an internal network.
- Pick choice 2 when you want one entry page for everyone.

The tests cover these parts.

- A staff login with `kc_idp_hint`.
- A login of a home user through the entry realm in the same home realm.
- One staff login that reaches a second home realm with no login page.
- The rejection of the linked user at the entry realm, with the staff realm excluded.
- With the searched staff realm, a staff login at the entry realm and then a home realm with no login page.
- With the searched staff realm, the limit of `max-candidates` that rejects the staff user.
- With the searched staff realm, the mapper that keeps the staff user logging in after more home realms than `max-candidates`, by username and by email.
- With the searched staff realm, the failure count of a wrong password.

They do not cover the second factor of the staff realm, a disabled staff user, or the page "Account already exists".
See [Security](security.md#the-staff-realm) for the risks.

## Try the example

You need Docker, Java 21, and a checkout of this repository.

Build the jar and start Keycloak with the jar and the example realms.

```sh
./gradlew jar
JAR=$(ls "$PWD"/build/libs/keycloak-cross-realm-login-*.jar)
docker run --rm -p 8080:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin \
  -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -v "$JAR:/opt/keycloak/providers/keycloak-cross-realm-login.jar:ro" \
  -v "$PWD/docs/example:/opt/keycloak/data/import:ro" \
  quay.io/keycloak/keycloak:26.8.2 start-dev --import-realm
```

Wait for the log line "Import finished successfully".
`start-dev` uses a built-in database and is only for a try. The project tests PostgreSQL.
Keycloak replaces `${NAME}` in import files with the environment variable `NAME` at startup, when it exists.
The user profile in the files has `${username}` and similar texts. They stay as they are, unless an environment variable of that name exists.

The admin console is at `http://localhost:8080/admin` with `admin` and `admin`.
There are three realms, `example-entry`, `example-clinic-a`, and `example-clinic-b`.

| Realm | Username | Email | Password |
|---|---|---|---|
| `example-clinic-a` | `mika@clinic-a` | `mika@clinic-a.example.org` | `mika-password` |
| `example-clinic-a` | `taro@clinic-a` | none | `taro-password` |
| `example-clinic-b` | `rina@clinic-b` | `rina@clinic-b.example.org` | `rina-password` |
| `example-clinic-b` | `sota@clinic-b` | none | `sota-password` |

The redirect URI of the application is `http://localhost:3000/callback`.
Nothing listens there, so the browser shows an error page after the login. The code is in the address bar.

1. First step. Open the entry realm in a browser.

   ```
   http://localhost:8080/realms/example-entry/protocol/openid-connect/auth?client_id=example-app&response_type=code&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fcallback
   ```

   Log in with `mika@clinic-a` or with `mika@clinic-a.example.org`, and the password `mika-password`.
   Copy the `code` from the address bar and read the ID token.

   ```sh
   curl -s http://localhost:8080/realms/example-entry/protocol/openid-connect/token \
     -d grant_type=authorization_code -d client_id=example-app -d code=<code> \
     --data-urlencode redirect_uri=http://localhost:3000/callback \
     | jq -r .id_token \
     | jq -R 'split(".")[1] | gsub("-";"+") | gsub("_";"/") | @base64d | fromjson'
   ```

   The claim `home_realm` is `example-clinic-a`. The claim `home_realm_display_name` is `Clinic A`.
2. Second step. In the same browser, open the home realm named by the claim.

   ```
   http://localhost:8080/realms/example-clinic-a/protocol/openid-connect/auth?client_id=example-app&response_type=code&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fcallback&kc_idp_hint=entry
   ```

   There is no login page. The address bar has a new code. Exchange it at the token endpoint of `example-clinic-a` as above.
   The ID token is now from `example-clinic-a`, and the subject is the real user of that realm.
3. Check the entry session. Open the URL of step 1 with `&prompt=none` added.
   The redirect has `error=login_required`, because the second step removed the entry session.

A user with a passkey can use the passkey button on the shared page instead of the password.
Register one first with the required action `webauthn-register-passwordless` of the home realm.

## Run the example in the tests

`ExampleSetupIT` imports the files in `docs/example` and runs both steps in a browser.
It also checks the settings that this guide names, for example the cache policy, the empty search, the required actions, and the username pattern.
The test creates the realms through the admin API and changes only the URLs that the browser reaches, because the test Keycloak runs on a mapped port.
The URLs that the server reaches stay as in the files.
