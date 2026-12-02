# Decisions

This document records the design choices of the project and their reasons.
Each choice was discussed in an issue with the label `decision`. The issue is closed when the choice is written here.

## Which realms the entry realm searches

Decided in [#7](https://github.com/exoego/keycloak-cross-realm-login/issues/7).

The entry realm searches every enabled realm, except these.

- `master`
- The entry realm itself
- A disabled realm
- A realm whose ID is in the server setting `excluded-realm-ids`

The setting belongs to the server, not to a realm. It holds realm IDs, separated by commas.

```
--spi-cross-realm-login--default--excluded-realm-ids=<realm id>,<realm id>
```

The extension has its own SPI `cross-realm-login` for its settings. The lookup of candidates is the provider of that SPI.

Reasons.

- The purpose of the extension is a login across realms. A new tenant works with no extra step.
- The list is for a few special realms, such as a realm for internal staff or for tests.
- A realm is excluded by its ID, because the ID stays when the realm is renamed.
- Only the operator of the server can change a server setting. An administrator of the entry realm cannot remove a realm from the list.

What this gives up.

- A realm cannot keep itself out. Only the operator of the server can exclude it.
- A new realm is searched from the moment it exists. A special realm must be added to the list before it gets users.

### An entry that matches no realm

Decided in [#40](https://github.com/exoego/keycloak-cross-realm-login/issues/40).

Keycloak logs one warning for each entry of `excluded-realm-ids` that is the ID of no realm. It checks once at startup, after the realm import. The server starts as usual and the lookup ignores the entry. When the check itself fails, Keycloak logs that as a warning and still starts.

The warning names the entry and says that the setting takes realm IDs and not names. Apart from the entry, it prints no realm ID and no realm name. A character of the entry that cannot be seen is printed as its code point, such as `<U+200B>`.

Reasons.

- A realm that the import creates already exists at the check, so a correct entry gets no warning.
- The operator sees the mistake in the startup log, where they read the other messages of the start.
- The server keeps running, so a wrong entry does not take the login down.

Other choices.

- Stopping the server was not chosen. A restart would fail after an excluded realm is deleted.
- A warning at the first lookup was not chosen. It is far from the startup log.
- A check in `postInit` itself was not chosen. It runs before the realm import, so an imported realm would get a warning.
- Only a document was not chosen. The operator would never see the mistake.

What this gives up.

- A realm that is created later with that ID is not known at the check. It gets the warning until the next start with the realm present.
- A realm that is deleted and created again while the server runs gets a new ID, unless it is created with the same ID. Then its entry matches no realm and the realm is searched. No warning is logged until the next start.
- The commands `import`, `export`, and `bootstrap-admin` of `kc.sh` start Keycloak too. They log the warning for an entry whose realm does not exist yet.

## Whether users of a user federation log in

Decided in [#41](https://github.com/exoego/keycloak-cross-realm-login/issues/41).

A user that Keycloak imported from a user federation is a candidate. The lookup checks the identifier and the verified flag again with the loaded user. A federation that does not answer does not stop the other candidates.

Reasons.

- The entry realm is the one login page for all home realms. A user of a realm with LDAP needs it to reach its own realm.
- The limits matter only when one identifier is in several realms, apart from the import.

Other choices.

- Leaving federated users out was not chosen. They would have to log in at the home realm directly.
- A new session for each home realm was not chosen. See "Whether each home realm gets its own session".

What this gives up.

- Five limits, such as the import, the delay, and the password that goes to each federation. See [Users of a user federation](security.md#users-of-a-user-federation).

## Which databases are supported

Decided in [#42](https://github.com/exoego/keycloak-cross-realm-login/issues/42).

PostgreSQL only. The other databases of Keycloak may work, and nothing tests them.

Reasons.

- CI rows for databases that nobody plans to use cost time and upkeep.
- The lookup compares the identifier again in Java, as Keycloak does. That keeps the result right with a collation that ignores accents, as in MySQL and MariaDB. It does no harm on PostgreSQL.

[#43](https://github.com/exoego/keycloak-cross-realm-login/issues/43) is the work to support more databases.

## How much one failed login can do across realms

Decided in [#39](https://github.com/exoego/keycloak-cross-realm-login/issues/39).

One request at the entry realm reaches every home realm with a candidate. A direct login reaches one realm. So one request can count failures for several users and run several password hash checks.

The extension limits the number of candidates of one request.

```
--spi-cross-realm-login--default--max-candidates=10
```

The default is 10. A value that is not a whole number of 1 or more stops Keycloak from starting. The message names the setting.

The lookup counts the candidates before it loads any user. So an identifier with many candidates costs no more than one with few. When an identifier has more candidates, the lookup returns none. The login then fails like a login with an unknown identifier.

- No password is checked. One dummy hash runs, as for an unknown identifier.
- The reset of the password sends no mail, as for an unknown identifier. The page is the same.
- The page is the same as for a wrong password.
- No failure is counted in any home realm.
- A warning in the log says how many candidates there were. It names no realm and no identifier.

The login never checks only some of the candidates. Then the order would decide which realms are checked, and a user in a realm past the limit could never log in.

The extension has no rate limit. Keycloak has none of its own, and one in the extension would need a counter that all nodes of a cluster share. The operator limits the login of the entry realm in front of Keycloak, for example in a WAF or a reverse proxy.

Identifiers must not collide across realms.

- An email address does not.
- A user without an email address gets a username of the form `<name>@<organization>`. Each home realm enforces the form with a `pattern` validator on the username in its user profile.

Reasons.

- With such identifiers, two candidates of one identifier are almost always one person with accounts in several realms. Nobody is expected to have many such accounts. So the limit costs nothing in practice.
- The limit caps the hash checks and the lockouts of one request when the data is not as expected.

What stays possible.

- One request still counts a failure for each candidate, up to the limit.
- A user with more accounts than the limit cannot use the shared page. That user logs in at a home realm directly.
- A username that does not follow the form collides with users of other realms. Above the limit, none of them can use the shared page.

A temporary lockout in the home realms is safer than a permanent one.

## When the password failures of a home user reset

Decided in [#70](https://github.com/exoego/keycloak-cross-realm-login/issues/70).

A login through the entry realm ends in the home realm as a brokered login. Keycloak resets the password failures of a user only at the end of a login that used a password, an OTP or a recovery code there. A brokered login uses none of them in the home realm, unless the home realm asks for an OTP after it. So without help, the failures stay until the failure reset time of the home realm passes.

The extension makes a brokered login count as a password login in the home realm when the person used a password at the entry realm.

- The entry realm notes in its user session whether the person used a password or a passkey.
- The authenticators of the extension in the home realm read that note. They find the session of the entry realm by the session ID that the broker keeps.
- After a password, they record a password credential. Keycloak then resets the failures when the whole flow of the home realm ends, after any second factor there.
- After a passkey, they record a passkey credential. Keycloak does not reset password failures after a passkey, also not in a direct login.

Reasons.

- The reset comes at the same point as in a direct login, after the second factor.
- A reset at the entry realm would let someone who knows the password clear the failures before each try of the second factor.
- A login with a passkey behaves as in Keycloak.

What stays possible.

- When the session of the entry realm is gone before the home realm reads it, only a right OTP code of the home realm resets the failures. Without one, only the failure reset time applies.

Costs.

- The home realm reads a session of the entry realm. This works because both realms run in one Keycloak.
- A later login through the stored link skips the first broker login flow. So the post broker login flow must record the credential too.

Options not taken.

- Keep the behavior of Keycloak. Only the failure reset time of the home realm resets the failures.
  - Good: no code, and no new way to clear the failures.
  - Bad: a user who logs in only through the entry realm keeps old failures until that time passes, so fewer new failures lock the user out. A direct login resets them at once. A strict limit in the home realm makes this worse. With the default limit of 30 it hardly matters.
- Reset at the entry realm when the password matches.
  - Good: the simplest, and it does not depend on the setup of the broker.
  - Bad: someone who knows the password can clear the failures at the entry realm before each try of the second factor in the home realm. Then the second factor has no limit.
- Record a password credential in the home realm for every brokered login.
  - Good: no note in the session of the entry realm.
  - Bad: a login with a passkey would reset the password failures. A direct login with a passkey does not.

## How the second factor of a home realm is asked

Decided in [#20](https://github.com/exoego/keycloak-cross-realm-login/issues/20).

The home realm asks for the second factor in its post broker login flow. The extension adds no code for it.

- The flow has the cleanup of the entry session first, then a conditional subflow with "Condition - user configured" and "OTP Form".
- "Condition - credential" in the subflow skips the second factor after a passkey. It reads the credential that the authenticators of the extension record in the home realm.
- A right code resets the password failures, also after a passkey. Keycloak resets them after every login that used an OTP.

Reasons.

- The home realm keeps its own rule and its own credentials. Each home realm can differ.
- It works with the standard steps of Keycloak. The integration tests log in with a right code, a wrong code, no OTP, a first and a later login, and a passkey.
- A wrong code counts as a failure of the home user, and the password failures reset only after the right code.
- A user without a second factor sees no extra page.

Costs.

- The user sees a page of the entry realm and then a page of the home realm.
- The browser flow of the home realm does not run after brokering. An administrator must repeat its second factor in the post broker login flow. The cleanup step stops the login when it is missing. See "How a missing second factor in a home realm is noticed".
- The entry realm names the home realm and issues its token after the first factor only.

Options not taken.

- The entry realm asks, with the OTP credential of the home realm.
  - Good: the user sees pages of one realm only.
  - Bad: one more authenticator that reads credentials across realms. The rule of each home realm, such as who needs a second factor and which kinds count, must be rebuilt in the entry realm. With several matches, the second factor comes before the user chose a realm.
- Out of scope.
  - Good: no work.
  - Bad: a login through the entry realm gets around the second factor of the home realm with no documented way to keep it.

## How a user with no password or passkey logs in

Decided in [#21](https://github.com/exoego/keycloak-cross-realm-login/issues/21).

A user with no password or passkey in Keycloak logs in through a direct link to their home realm. There they use the identity provider of the home realm, for example the SAML of their company.

The password login of the entry realm treats such a user like an unknown identifier. It counts no failure, writes no event, and hashes a dummy password.

Reasons.

- Nothing leaks to a caller with no login. The caller cannot lock the user and cannot tell the user from an unknown identifier.
- It needs no custom code for the login itself.
- It needs no lookup before the authentication. This extension exists to avoid that lookup.

Costs.

- There is no single shared page for everyone.
- The client or the user must know the home realm.

Options not taken.

- A separate identifier step that sends the user to the identity provider.
  - Good: everyone starts on the shared page.
  - Bad: it brings back a lookup before the authentication. It tells a caller that the identifier belongs to a realm with that provider. It needs an authenticator and a mapping from the identifier to the provider.
- An identity provider button on the shared page.
  - Good: no lookup and no new authenticator.
  - Bad: it shows the list of providers to everyone. It works only with few providers.

## How a client comes back after the entry session is removed

Decided in [#22](https://github.com/exoego/keycloak-cross-realm-login/issues/22).

The client remembers the home realm and goes there first. The extension adds no code for it.

- At the first login, the client reads the claim `home_realm` from the token of the entry realm and stores the name.
- When it comes back, it sends the authorization request to the stored home realm with `prompt=none`. With a live session there, it gets a code and no page.
- With no session, the home realm answers `login_required`. The client then starts again at the entry realm.
- At logout, the client uses the end session endpoint of the home realm with `id_token_hint`, and forgets the name. No realm keeps a session of the user.

Reasons.

- The entry session is gone, so the entry realm cannot know the user. The home realm has the only session, so the client must ask it.
- It needs no new code in Keycloak, and no second session to keep in step.
- The stored name is only a hint. It grants nothing. A name of another home realm finds no session, so the client falls back to the entry realm.
- `prompt=none` never shows a page. A plain request with `kc_idp_hint` would show the login page of the entry realm when the home realm has no session. A person who then logs in as a user of another home realm ends on an error page.

Costs.

- Every client must store the name and follow the three steps.
- A stored name that is no realm, or a realm that does not know the client, ends on an error page of Keycloak. The client gets no answer, so it must keep others from writing the name.
- Single sign-on works only between clients that share the stored name. A cookie of a shared parent domain or the storage of one origin can share it.
- The stored name shows the tenant of the person to anyone who can read that storage of the browser.

Options not taken.

- Keep the entry session as long as the home session.
  - Good: the entry realm still finds a session, so a client needs no stored name.
  - Bad: there are two sessions for one login. Logout must end both, which needs code for logout propagation. It undoes the removal of the entry session.
- The entry realm finds a live home realm session by a cookie.
  - Good: the client needs no stored name.
  - Bad: the cookies of Keycloak are scoped to the path of one realm. So it needs a custom cookie and an authenticator that reads the session of another realm.

## How a user resets a password from the entry realm

Decided in [#23](https://github.com/exoego/keycloak-cross-realm-login/issues/23).

The entry realm has a reset step that mails every candidate. The step finds the candidates with the same lookup as the password login. For each candidate, it sends the standard reset mail of the home realm. The link is a standard reset action token of the home realm. The home realm then runs its own reset flow. The extension adds no handler for the link.

A home realm sends a mail only when its "Forgot password" is on, the user is enabled, and the user has a verified email. The page always answers with the standard "email sent" message.

Reasons.

- The page does not depend on whether a candidate exists. A caller cannot tell a known identifier from an unknown one by the page.
- A mail goes only to a verified email address.
- The password changes in the home realm, by its own reset flow and its own rules. The entry realm stores no credential and still stores none.
- It needs no new handler. The standard token handler of the home realm checks the link.

Costs.

- One request can send several mails.
- Anyone who knows an identifier can make those mails arrive. This is the same as the standard reset of each home realm. Nothing limits it yet.
- The answer takes longer when more mails are sent, so the time can show that a mail went out.
- After the reset, the user ends in the home realm and not at the client they came from.

Options not taken.

- No reset link on the shared page. Only an administrator of the home realm can reset a password.
  - Good: no new step and no mail from the entry realm.
  - Bad: the user cannot reset a password alone. The shared page offers no way out of a forgotten password.
- A link that asks for the realm first.
  - Good: one mail at most, and no mail for a realm the user did not name.
  - Bad: the user must know the realm. This extension assumes that the user does not.

## How the ID of a proxy user is split

Decided in [#60](https://github.com/exoego/keycloak-cross-realm-login/issues/60).

The ID of a proxy user ends with `<home realm ID>:<home user ID>`. The extension splits it at the first colon and does not encode the two parts.

Reasons.

- Keycloak refuses a realm ID with a colon, on creation and on import. So the first colon always ends the realm ID.
- A user ID can have a colon, for example after an import. The split keeps it whole, because everything after the first colon is the user ID.
- A pair of plain IDs stays readable in the `sub` claim.

Other choices.

- Encoding each part was not chosen. It is code for a case that Keycloak does not allow.

What this gives up.

- A realm with a colon in its ID can exist only in a database that an old Keycloak filled, before version 11. Its users cannot log in at the entry realm.

## Who manages the realms

Decided in [#63](https://github.com/exoego/keycloak-cross-realm-login/issues/63).

The extension assumes that the operator of the whole Keycloak server manages every realm and the users of every realm. A home realm has no administrator of its own who is outside that operator. The extension has no defence against an administrator of one realm who attacks the users of another realm.

Reasons.

- A failed login counts a failure only when no candidate matched, because two different people can share an identifier. Someone who manages the users of one realm can use this to guess the password of a user in another realm. They make a user with the same identifier, set its password to each guess, and log in at the entry realm. A wrong guess matches only their user, so the other realm counts no failure and gets no event. A right guess shows the realm chooser.
- With one operator for all realms, nobody outside the operator can make such a user.
- Each defence in the code costs normal users something. See the other choices.

Other choices.

- Letting a new password not shield was not chosen. When the password of the matched candidate was set recently, the other candidates would count a failure. A person who changes a password in one realm would then add failures to their own accounts in other realms.
- Writing only an event for the other candidates was not chosen. It stops nothing, and a person with accounts in several realms would leave such an event at every login.
- Counting a failure for every candidate with a wrong password was not chosen. One person with one email and different passwords in several realms is common.

What this gives up.

- A server where each realm has its own administrators cannot use the extension safely. The right to manage users in one realm is enough for the attack. It works with a username, and with an email that the administrator marks as verified.

## How the extension tells the entry realm

Decided in [#78](https://github.com/exoego/keycloak-cross-realm-login/issues/78).

The extension accepts a login only when the ID token that the identity provider sent is signed with a key of the realm that owns the component in the subject. It checks this with the keys of that realm, and the subject of the token must be the subject of the login. The check is made in the step "Cross Realm Link" and in the step "Cross Realm Session Cleanup".

Reasons.

- The component ID and the user ID are in tokens, so any identity provider can send a subject that names a user of a home realm. The signature is the only thing that such a provider cannot forge.
- The check does not depend on the settings of the identity provider, such as the issuer or the switch for the signature check.
- The check does not depend on host names, so different URLs for the front channel and the back channel cannot break it.
- Keycloak itself refuses an ID token that is expired or that was made for another client. So a token that the entry realm signed for one client cannot be sent again through another provider.
- An ID token of the entry realm always has a session ID. So the cleanup needs no check for a missing one.

Other choices.

- Comparing the issuer string was not chosen. The issuer depends on the host name that the entry realm is reached by, and on the settings of the identity provider. A wrong setup or another provider can send any string.

What this gives up.

- The identity provider must be of type OpenID Connect and must send an ID token. Another type cannot log in.

## How a passkey is named

Decided in [#67](https://github.com/exoego/keycloak-cross-realm-login/issues/67).

The extension ships the login theme `cross-realm-passkey`. A home realm uses it, or extends it. The theme has a copy of the template `webauthn-register.ftl` of the theme `keycloak.v2`. It passes `<username> @ <realm label>` as the username to the script of Keycloak. The label is the display name of the realm, or the realm name when the display name is empty. The chooser page of the entry realm uses the same rule.

Reasons.

- The name is set only when the passkey is registered, and the page of the home realm does it.
- The entry realm cannot change the name at login.
- Keycloak has no setting and no hook for the name.
- The copy changes one line, so a later update of the copy is easy.

Other choices.

- Letting each home realm override the template itself was not chosen. Every home realm would keep its own copy.
- An own registration step was not chosen. It must copy a large method of Keycloak.
- `PublicKeyCredential.signalCurrentUserDetails()` was not chosen. Only some browsers support it.

What this gives up.

- The extension keeps a copy of a Keycloak template up to date.
- Passkeys that exist keep their name.
- A theme that does not extend `keycloak.v2` has to copy the line itself.

## Which realms can be an entry realm

Decided in [#79](https://github.com/exoego/keycloak-cross-realm-login/issues/79).

Any realm can be an entry realm. A realm becomes one when it gets the user storage `cross-realm-users` and the step "Cross Realm Password". No server setting names the realms that may do this.

Reasons.

- Only someone who manages a realm can add the user storage and the step. The operator of the server manages every realm. See "Who manages the realms".
- A setting would guard against an administrator of one realm who makes that realm a second entry realm. The extension does not defend against such an administrator in other places either.

Other choices.

- A server setting that names the entry realms was not chosen. It is one more setting to keep right, for a case that the premise rules out.

What this gives up.

- Someone who can manage one realm can make it an entry realm. That realm shows the username, the email, and the name of users of other realms to its administrators who know the user IDs. Its login page checks passwords of users of every other realm. Its administrators can impersonate the proxy user of such a user, and the token belongs to their own realm, so no home realm accepts it.

## Whether each home realm gets its own session

Decided in [#91](https://github.com/exoego/keycloak-cross-realm-login/issues/91).

The extension checks every home realm in the session of the request. A home realm does not get a session of its own.

Reasons.

- One problem is known. Keycloak builds the reader of the vault once for each session, and the reader keeps the realm it was built with. When one request reads vault references of two home realms, the second realm gets the secret of the first.
- It happens only when a home realm uses the vault and one identifier is in two home realms.
- No other provider that keeps the realm like this was found in the code of Keycloak.

Other choices.

- A new session for each home realm was not chosen. The loading of users, the events, the brute force protection, and the transactions would all change, and each candidate would take one more database connection.
- A vault provider of the extension that reads the realm on each call was not chosen. The operator would have to replace the vault of the whole server with it.

What this gives up.

- A home realm that shares an identifier with another home realm cannot keep a secret in the vault. See limit 5 in [Users of a user federation](security.md#users-of-a-user-federation).

## How a missing second factor in a home realm is noticed

Decided in [#81](https://github.com/exoego/keycloak-cross-realm-login/issues/81).

The step "Cross Realm Session Cleanup" stops the login when the browser flow of the home realm has a second factor step and the post broker login flow of the identity provider has none. The user sees the error page, and the log says which realm and which identity provider to fix.

- A second factor step is a step that is not disabled and whose kind is OTP, WebAuthn two-factor, or recovery code. The check looks inside subflows at any depth. A disabled subflow hides its steps.
- The setting "Require a second factor step" of the step turns the check off. It is on by default.

Reasons.

- The browser flow does not run after brokering. A second factor that lives only there is skipped, and the password alone logs in.
- The default browser flow of a new realm already has an OTP step. So a home realm with a cleanup-only post broker login flow is a likely mistake and not a rare one.
- A stopped login shows the mistake at the first login of the operator, before a user gets in without a second factor.

Other choices.

- A warning in the log only was not chosen. Nobody notices without reading the log.
- A check of the user was not chosen. It needs one more step at the end of the flow, and it shows only when a user with an OTP logs in.

What this gives up.

- The check does not catch a step of another extension that does not name its kind. It does not catch a second factor step in the post broker login flow that is under a condition that never holds. It does not catch a home realm whose identity provider has no post broker login flow or no cleanup step. It does not catch a browser flow that a client overrides.
- A realm that wants a second factor only in the browser flow must turn the check off.

## How staff enter several home realms

Decided in [#104](https://github.com/exoego/keycloak-cross-realm-login/issues/104) and [#106](https://github.com/exoego/keycloak-cross-realm-login/issues/106).

Staff use the standard identity brokering of Keycloak. A staff realm holds the staff users. Each home realm has a second identity provider that points at the staff realm and uses the standard first broker login flow. The extension adds no code for it. The extension supports two setups and the operator picks one. The staff realm is in `excluded-realm-ids`, so the entry realm does not search it. Or the staff realm is not excluded, so the entry realm searches it and staff log in on the entry page.

Reasons.

- The standard identity brokering already does the job. A staff user logs in at the home realm with `kc_idp_hint`, and the session of the staff realm is reused for the next home realm.
- The extension does not have to know the staff. The staff provider needs no step of the extension.
- The security model has no user that can enter every realm, and this choice adds none.

Other choices.

- A user in each home realm that logs in at the entry realm works today. It was not chosen. Each realm needs its own password or passkey, each realm needs its own login, and the user counts against `max-candidates`.
- A user of the extension that can enter every realm was not chosen. It is new code and a new power that the security model does not have.

What this gives up.

- The staff realm is a key to every home realm that trusts it.
- The entry login page does not offer this path. The client must offer it.
- The first staff login creates a user in each home realm. These users stay when the staff user is disabled.
- With a searched staff realm, the users that staff logins created in the home realms count for `max-candidates`. A username mapper in the staff provider and "Trust Email" off avoid this.
