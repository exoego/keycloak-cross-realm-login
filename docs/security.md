# Security model

This document helps an operator judge the extension before installing it.
It says what the extension protects, who it trusts, and where its limits are.
The terms are in [Concepts](concepts.md). The design choices are in [Decisions](decisions.md). The steps to set up the realms are in the [Setup guide](setup.md).

## Who this is for

The extension runs inside Keycloak and reads the users of all home realms from the database of Keycloak.
It is made for a server where one operator manages every realm and the users of every realm.
A home realm has no administrator of its own who is outside that operator.
The extension has no defence against an administrator of one realm who attacks the users of another realm.
See "Who manages the realms" in [Decisions](decisions.md#who-manages-the-realms).
The sections below say what an administrator of each kind of realm can do, so the operator knows what a delegated right would give away.

The entry realm stores no user and no credential. A test checks that nothing about the user is stored in it.

## The goal

A caller who is not logged in must not learn whether an identifier exists, or which home realm it belongs to.

The shared login page answers with the same page and the same message, "Invalid username or password.", in all these cases.

| Case | Test |
|---|---|
| An unknown identifier | `PasswordLoginIT` |
| A known identifier with a wrong password | `PasswordLoginIT` |
| An empty password | `PasswordLoginIT` |
| A user with no password | `HomeRealmBruteForceIT` |
| A locked-out user, with the right or a wrong password | `HomeRealmBruteForceIT` |
| A disabled user | `PasswordLoginIT`, `HomeRealmBruteForceIT` |
| A user of a disabled realm, an excluded realm, `master`, or the entry realm | `PasswordLoginIT`, `CandidatesIT` |

Three of these tests compare the form itself and not only the message.
Those are the wrong password against the unknown identifier, the user with no password against the unknown identifier, and the locked-out user against the wrong password.

These things are not the same for all cases.

- A wrong password makes each home realm with a candidate count a failed login, when its brute force protection is on.
  The home realm also writes a `LOGIN_ERROR` event, when its events are on.
  The event has the identifier that the caller typed and the address of the caller.
  The administrators of that home realm and its event listeners see it.
  A locked-out candidate gets an event with the lockout error and no failure.
  A user with no password gets neither.
- The time of the answer differs. See "Timing".
- When the password matches in several home realms, the page asks which realm to use.
  A caller sees this page only after the right password, so it shows nothing to a caller who has no password.

The password reset page answers with the standard "email sent" message for an unknown identifier, an unverified email, a disabled user, a user with no email, and a home realm with "Forgot password" off.
An empty identifier gets the standard error of Keycloak, which reveals nothing.
Tests are in `PasswordResetIT`.
Mails go out while the request waits, so the time can show that a mail was sent. See "Password reset" in the [README](../README.md#password-reset).

The passkey path answers every failure with the one message "Passkey authentication result is invalid.".
That covers a user ID of no user, a user with no passkey, a locked-out user, a home realm that offers no passkeys, and a forged signature.
Tests are in `CrossRealmPasskeyIT` and `HomeRealmControlsLoginIT`.
This message differs from the one of the password path.
The passkey path runs no dummy hash, so the time of an answer can differ between the ID of a user and an ID of no user.
A caller needs the ID of a user to see this, and Keycloak makes user IDs random.
A failed passkey writes an event and counts no failure, as the [README](../README.md#passkeys) says.

## Who has which power

| Who | What they can do |
|---|---|
| A caller who is not logged in | Send logins and reset requests. The extension has no rate limit. |
| The operator of the server | Everything. The server settings `excluded-realm-ids` and `max-candidates` and the jar are theirs. |
| An administrator of the entry realm | Log in as any home user. See below. |
| An administrator of a home realm | Set the email and the verified flag of the users of the realm. See "Claims of the entry token". Make users that collide with users of other realms. |
| Anyone who can create a realm | Add users that the entry realm searches, at once. See "Which realms are searched". |

## Administrators of the entry realm

An administrator of the entry realm can log in as any home user.
No change of a flow is needed.

- The administrator impersonates the proxy user of the home user.
  The role `impersonation` of the realm management client of the entry realm is enough.
  Keycloak does not know that the user lives in another realm.
- The administrator needs the proxy user ID, `f:<component ID>:<home realm ID>:<home user ID>`.
  Searching the entry realm finds nobody, so the ID must come from somewhere else.
- The impersonation gives an entry session.
  The token of the entry realm names the home realm in the claim `home_realm`.
  The second step then logs in the home user at the home realm with no password.
- The home realm still applies its own checks.
  The user must be enabled and not locked out, the post broker login flow runs with its second factor if it has one, and required actions run.
- The home realm removes the entry session, as after a normal login.
- An administrator who can change the clients of the entry realm has a second way.
  A mapper on the confidential client of the home realm in the entry realm can set the claim `sub`.
  A test does this and gets a code at the home realm.

A test impersonates a proxy user, goes through the second step, and gets the token of the home user.

So treat the entry realm like `master`.
Give its administrator roles only to people who may act as any user of any home realm.
The home realm cannot tell a real first step from a forged token of the entry realm.
It trusts every token that the entry realm signs.

## What the home realm trusts

The home realm trusts the token of the entry realm.
It checks these things, and a test covers each of them.

The step "Cross Realm Link" runs at the first login through the identity provider.
It links the identity only when all of these hold.

- The subject has the form `f:<component ID>:<realm ID>:<user ID>`.
  The realm ID has no colon, because Keycloak refuses one. The user ID can have a colon.
- The component ID belongs to a user storage of the type `cross-realm-users`.
- The realm ID is the ID of this home realm.
- The ID token that the identity provider sent is signed with a key of the realm that owns the component, and its subject is the subject of the login.
  This holds for the entry realm only. The settings of the identity provider do not matter.
- The user ID is a user of this home realm, and the user is enabled.
- The user is not locked out by the brute force protection of this home realm.

Any other subject ends on an error page. Nothing is created and nothing is asked.

The step "Cross Realm Session Cleanup" runs at every login through the identity provider, when it is set as the post login flow.
It refuses the login when the ID token is not signed by the entry realm of the subject, before it reads or removes a session.
It also refuses the login when the subject names another user than the one being logged in.
So a user who links another identity from the account console cannot log in with it.
It removes only a session of the user that the subject names.

The home realm keeps its own rules.

- A user who is disabled or locked out between the two steps is refused, and so is a realm that is disabled between them.
- A passkey is accepted only when the home realm offers passkeys, with the relying party ID and the user verification of the home realm.
- An expired password asks for a new one. A required action runs before the client gets a code.
- The password is rehashed by the policy of the home realm.
- The tokens of the home realm are the same as after a direct login, apart from the session claims.

A second factor of the home realm is asked in the post broker login flow.
See "Second factor in the home realm" in the [README](../README.md#second-factor-in-the-home-realm).

The home realm does not check these things.

- That the entry realm is a realm that the operator meant to be an entry realm.
  Any realm can use the user storage and the password step.
  An administrator of one realm can make it a second entry realm.
  That realm shows the username, the email, and the name of users of other realms to its administrators who know the user IDs, and its login page checks passwords of users of every other realm.
  No setting limits this. Only the operator of the server manages realms.
  See "Which realms can be an entry realm" in [Decisions](decisions.md#which-realms-can-be-an-entry-realm).
- That a second factor was set up.
  A rule that lives only in the browser flow of the home realm does not run after the entry realm.
  The step "Cross Realm Session Cleanup" stops the login when the browser flow of the home realm has a second factor step and the post broker login flow has none.
  The check does not catch these cases.
  - A step of another extension that does not name its kind as OTP, WebAuthn two-factor, or recovery code.
  - A second factor step in the post broker login flow that is under a condition that never holds.
  - A home realm whose identity provider has no post broker login flow, or no cleanup step in it.
  - A browser flow that a client overrides. The check reads the browser flow of the realm only.
  A realm that turns the check off in the step has the same gap.
- That the entry realm checked a credential.
  A token that the entry realm signs is enough.

The token of the entry realm is issued after the first factor only.
It does not show that the second factor of the home realm passed.

## Claims of the entry token

The proxy user takes these values from the home user when the entry realm reads it.

- The username.
- The email address and whether it is verified.
- The first name and the last name.

The entry realm does not cache them, so a change in the home realm shows at the next login.
An administrator of a home realm chooses the username of a new user and can change the email and the verified flag at any time.
A test changes the email and the verified flag and sees them in the next token.

So only the claim `sub` says who a person is, and the claim `home_realm` says where.
The claim `sub` holds the ID of the home realm and the ID of the home user.
The claim `home_realm` is the name of the home realm.
Two home realms can give the same username to two people.
Two home realms can give the same email address to two people, with the verified flag on.

Use `sub` to tell people apart.
Do not link accounts by the username or the email of the entry token.

This matters for any realm or client that reads the entry token and links an account by email or by username.
The default first broker login flow of Keycloak does not link on the email alone.
It asks the person to verify the existing account by mail or by password.
A flow that links without proof links on them.
An example is a flow with the step "Automatically set existing user".
With such a flow, an administrator of any home realm can create a user with the email or the username of a victim and log in at the entry realm.
Then the realm that runs the flow links the account of the victim to this login.
A realm that trusts the entry realm must not link accounts without proof.
A home realm must use the step "Cross Realm Link", which reads only the subject.

## Which realms are searched

The entry realm searches every enabled realm, except `master`, the entry realm, and the realms in `excluded-realm-ids`.
See "Which realms the entry realm searches" in [Decisions](decisions.md#which-realms-the-entry-realm-searches).
The lookup reads the database. It does not ask the realm providers of Keycloak.

- A new realm is searched from the moment it exists.
  Anyone who can create a realm on the server can add users that the entry realm searches.
  Add a special realm to the list before it gets users.
- An entry in `excluded-realm-ids` that is the ID of no realm is ignored.
  So a typo, or a realm name in place of an ID, keeps the realm in the search.
  Keycloak logs one warning for each such entry at startup, after the realm import.
  The server still starts, so read the log.
  The check runs only at startup.
  A realm that is deleted and created again while the server runs gets a new ID, unless it is created with the same ID.
  Then its entry matches no realm and the realm is searched.
  No warning is logged until the next start.
- A user of a user federation is a candidate once Keycloak imported it.
  See [Users of a user federation](#users-of-a-user-federation) for the limits.
- A service account is never a candidate.
  A user is a candidate by username, or by a verified email in a realm that allows login with email.
  Two users with one email address in one realm do not match by email.

## The staff realm

A staff realm lets staff enter several home realms. See [Staff who enter several home realms](setup.md#staff-who-enter-several-home-realms).
It is a key to every home realm that trusts it.
Whoever logs in to the staff realm as a staff user can enter all these home realms.
The extension does not limit this.

- Require a strong second factor or a passkey in the staff realm.
  The second factor of staff is asked in the staff realm.
  The staff provider of a home realm uses the standard first broker login flow, and the check of "Cross Realm Session Cleanup" for a missing second factor does not run for it.
  The tests do not cover the second factor of the staff realm.
- Disabling the staff user in the staff realm stops its logins at the home realms.
  The tests do not cover this.
  A session that already exists lasts until it ends.
- The users that the staff logins created in the home realms stay.
  They are linked to the staff user and have no password.
  They need their own cleanup.
- The standard first broker login flow can link the staff login to an existing user of the home realm.
  This happens when the staff user has the same username or email as that user.
  Keycloak then asks on the page "Account already exists".
  The tests do not cover this.
  Do not give a staff user the username or the email of a home user.
- The staff realm is either in `excluded-realm-ids` or searched by the entry realm.
  If it is excluded, no login at the entry realm checks a staff password.
  If the entry realm searches it, the entry page checks staff passwords like any other password.
  The brute force protection of the staff realm then applies to them.
  The second factor of the staff realm is asked in its post login flow.
  The tests do not cover this second factor.

## Where the password goes

The password that a caller types is checked against every candidate that has a password and is not locked out.
Keycloak checks it with the credential manager of the candidate.
For a user that Keycloak imported from a user federation, this passes the password to the federation of the home realm, for example an LDAP server.
So the federation of each home realm with a candidate receives the typed password, also when it belongs to a user of another home realm.
A locked-out candidate gets a dummy hash and no federation sees the password.

## Users of a user federation

A user that Keycloak imported from a user federation, for example LDAP, is a candidate like a local user.
The lookup reads the database row, then loads the user and checks the username, the email, and the verified flag again with the loaded user.
A federation can change these values when Keycloak loads the user.
These are the limits.

1. Only an imported user is found.
   A user that is in the directory but not in Keycloak yet is not found.
   Turn on the periodic sync in the federation of each home realm.
   A federation with "Import Users" off is not supported.
2. A federation that does not answer delays a user of another realm that shares the identifier.
   Keycloak asks the federation when it loads the candidate and again when it checks the password.
   Each call waits for the read timeout.
   The login of the local user still works, because the extension goes on without the candidate of a federation that does not answer.
   The user of that federation cannot log in until it answers again.
   In the tests, with a read timeout of 2 seconds, the login of the local user took about 6.4 seconds, against about 2.7 seconds when the directory answers.
   A stopped directory that refuses connections adds no visible delay.
   Set a short connection timeout and a short read timeout in the federation.
3. The typed password goes to the federation of each home realm with a candidate.
   A failed check can count in the lockout of the directory itself, for example Active Directory, and Keycloak does not control that.
   Do not use the same identifier in a realm with a directory and in another realm.
4. The brute force protector of Keycloak holds a lock on each user it checks until the request ends.
   A slow federation of a later candidate keeps the earlier candidates locked, and their direct logins wait.
   Short timeouts bound the wait.
5. Two home realms can keep the LDAP bind password as a vault reference, and one identifier can be in both realms.
   Then one realm gets the secret of the other, and the login of its user fails.
   Keycloak picks the realm of the vault once for each request.
   Each realm alone reads its own secret.
   Keep the bind password out of the vault in home realms, or do not use the same identifier in two of them.
   The same holds for any other vault reference that a home realm reads during a login at the entry realm.
   Only the bind password is tested.
   See "Whether each home realm gets its own session" in [Decisions](decisions.md#whether-each-home-realm-gets-its-own-session).

A check that fails because the federation does not answer does not count as a failed login.
So a user of the directory does not reach the brute force limit while the directory is down.
Keycloak logs a warning with the name of the realm.

Keycloak caches a loaded user by the cache policy of the federation.
The second check sees a change in the directory only after the cached user expires.

## Lockout across realms

One request at the entry realm reaches every home realm with a candidate, and a direct login reaches one.
See "How much one failed login can do across realms" in [Decisions](decisions.md#how-much-one-failed-login-can-do-across-realms).

- When no candidate matches, each candidate counts one failure in its home realm.
  A caller who knows an identifier of several realms can lock the user in each of them with one request.
  Use a temporary lockout in the home realms.
- A locked-out candidate is not checked and counts no failure. The page is the same as for a wrong password.
  Keycloak also locks a user for 60 seconds after two counted failures less than one second apart, with its default "quick login check".
- When one candidate matches the password, the others count no failure.
  Someone who manages the users of one home realm can use this to guess the password of a user in another realm, and the other realm sees nothing.
  They make a user with the same username, or with the same email marked as verified, and set its password to each guess.
  The extension does not stop this. Only the operator of the server manages users.
- When the right password belongs to a locked-out or disabled candidate, nothing matches.
  Every other candidate with a wrong password then counts a failure.
- A home realm with brute force protection off counts nothing.
  Nothing then limits the passwords that a caller can try at the entry realm for a user of that realm.
- An identifier with more candidates than `max-candidates` counts no failure in any realm.
  The page is the same as for a wrong password.
- A failed passkey counts no failure.

The extension has no rate limit.
Limit the login of the entry realm in front of Keycloak, for example in a reverse proxy or a WAF.

## Timing

The answer to a login takes a little longer for some cases.
These numbers show how much.
They come from one machine, so use them as a rough guide.

How they were measured.
A script posted the login form of the entry realm with a wrong password.
It ran 30 requests per case as a warm-up, and then 250 requests per case.
It mixed the cases in a random order in each round.
Keycloak 26.8.0 and PostgreSQL ran in containers on the same laptop, and the script talked to Keycloak over plain HTTP.
All realms used the default hash settings of Keycloak, which is Argon2.
The home realms had brute force protection and events on, with a failure limit that never locks and the quick login check off.
The realm of the locked-out user had a limit of two failures and a wait of one hour.

| Case | Median (ms) | Middle half (ms) |
|---|---|---|
| An unknown identifier | 20.2 | 18.9 to 24.5 |
| A user with no password | 20.0 | 19.0 to 23.4 |
| A locked-out user | 20.9 | 19.4 to 25.2 |
| A known identifier, one candidate | 24.4 | 22.4 to 30.1 |
| A disabled user with a wrong password | 24.6 | 22.4 to 30.7 |
| Two candidates | 38.8 | 35.9 to 46.2 |
| Three candidates | 52.1 | 49.1 to 63.2 |
| Four candidates | 64.4 | 61.5 to 74.3 |
| Five candidates | 79.1 | 74.6 to 95.1 |

Does the time tell a caller how many candidates exist?
Yes.
Each candidate with a password costs one hash check, about 14 ms here.
A few requests tell one candidate from two or more.

Does the time tell a caller whether an identifier exists?
Barely, when the hash cost is the same everywhere.

- With one candidate, a wrong password is about 4 ms slower than an unknown identifier.
  The home realm writes the failure and the event.
  A home realm with brute force protection and events off showed no gap.
  One request has a spread larger than 4 ms, so one request tells nothing.
  The average of many requests does.
- A user with no password, a locked-out user, and a disabled user with the right password answer within about 1 ms of an unknown identifier.
- Two or more candidates show after a few requests, as the table says.

The hash cost must be the same in the entry realm and in all home realms.

- An unknown identifier hashes once with the password policy of the entry realm.
- A known identifier is checked against the hash that is stored, with the algorithm and the iterations that the home realm used when the user set the password.
  The home realm rehashes it by its policy only after a right password.
- A locked-out user gets a dummy hash by the policy of the home realm.

| Hash of the home realm | Known identifier, entry realm with the default | Known identifier, entry realm with `pbkdf2-sha512` and 210000 iterations |
|---|---|---|
| Default, Argon2 | 25.8 ms | 26.6 ms |
| `pbkdf2-sha512`, 210000 iterations | 129.7 ms | 131.7 ms |
| Argon2, 20 iterations | 67.1 ms | 67.7 ms |
| `pbkdf2-sha256`, 1000 iterations | 8.3 ms | 8.4 ms |
| Unknown identifier | 21.4 ms | 124.9 ms |

The numbers are medians of 250 requests.

So a home realm with a costlier hash than the entry realm shows that an identifier exists with one request.
A home realm with a cheaper hash does so as well, in the other direction.
Giving the entry realm the costliest hash does not fix this.
It moves the gap to all realms with a cheaper hash.
Use the same algorithm and the same iterations in the entry realm and in all home realms.
Realms that set neither in their password policy all use the default of Keycloak, so they already match.
The memory and the parallelism of Argon2 are server settings, so they are the same everywhere.
A change of the policy changes a stored hash only after the next right password of the user.

## Password hashing cost

A request costs these hash checks.

- An empty password, or an identifier with no candidate that has a password, costs one dummy hash.
- Each candidate that has a password costs one check, or one dummy hash when it is locked out.
- A right password costs one more hash when the stored hash differs from the policy of the home realm.
  Keycloak rehashes then.
- Choosing a realm on the chooser page costs no hash.

So a request costs as many hashes as the identifier has candidates with a password.
The server setting `max-candidates` limits this number, 10 by default.
An identifier with more candidates costs one dummy hash.
Keep identifiers from colliding across realms with the username pattern in the [Setup guide](setup.md#username-pattern).

A caller who is not logged in can cause this cost.
Keycloak lets only as many Argon2 hashes run at once as there are CPU cores by default.
Other requests wait for them.

The brute force protection of a home realm limits the guesses against one user.
It does not limit the cost.
A locked-out candidate still costs a dummy hash on each request.

## Internal APIs and versions

The extension uses classes that Keycloak does not publish as an API.
They are in the artifacts `keycloak-services`, `keycloak-server-spi-private`, `keycloak-model-jpa`, and `keycloak-model-storage-private`.
The extension reads the tables of users, realms, and components with JPA queries, and it sets the context realm of a request.

`HomeRealmContext` sets the context realm to the home realm while the extension works on a candidate, and puts the old realm back.
A provider that reads the context realm during that time sees the home realm.
A test of the build checks that no other class sets it.

A new minor version of Keycloak can break the extension.
The jar is built against the Keycloak version in the version catalog.
The tests run on that version with Java 21 and 25, and again on Keycloak 26.8.0 with Java 21.
They run only on PostgreSQL.
Updates of Keycloak are checked by hand.
See "Supported versions" in the [README](../README.md#supported-versions).
