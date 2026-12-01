# Contributing

Thank you for your interest in this project.

## Rules

### Do not read copyleft source code for this work

Do not read the source code of projects under a copyleft license when you work on this project.
Copyleft licenses include GPL, AGPL, and LGPL.

You may read their public documentation to learn concepts and data models.
You may read the source code of projects under a permissive license, such as Apache 2.0, MIT, and BSD.
Keycloak is under Apache 2.0, so you may read its source code.

Check the license of a project before you open its source code.

### Write plain English

Write code, comments, documents, issues, and pull requests in plain English.
Use short sentences.

### Make every change through a pull request

Do not push to `main`.
Open a pull request and wait for the `Test gate` and `Lint gate` checks to pass.

### Keep comments short

Do not explain in a comment what the code already says.
Write a comment only for something the code cannot say, such as a reason.

## Labels

| Label | Use |
|---|---|
| `feature` | New feature |
| `bug` | Something does not work |
| `chore` | Build, CI, docs, and other upkeep |
| `decision` | A design choice. The issue is closed when the choice is written in `docs/decisions.md` |

## Build and test

```sh
./gradlew check
```

`check` runs the unit tests and the integration tests.
It also writes one coverage report for both, in `build/reports/jacoco/test`.
The provider runs in the JVM of Keycloak, so the integration tests put the JaCoCo agent into the container and read its data out.

The integration tests start Keycloak and PostgreSQL in containers, so they need Docker.
They log in with headless Chromium, driven by Playwright.
The browser runs on your machine, not in a container.
The first run downloads Chromium, about 100 MB.
The Gradle task `installBrowser` does it, and it is quick when the browser is already there.

The integration tests run in parallel and share one Keycloak.
A test that changes a realm or a user must make its own, as `TempRealm` does, and must not touch the realms of the JSON files.

To see the browser while you debug, add `-Pheaded`.

```sh
./gradlew integrationTest -Pheaded
```

To run the integration tests against another version of Keycloak, set `testKeycloakVersion`.

```sh
./gradlew integrationTest -PtestKeycloakVersion=26.8.0
```

Without it, the tests use the version in `gradle/libs.versions.toml`.

The compiler runs with every warning turned on, and with [Error Prone](https://errorprone.info/).
A warning fails the build. Fix the cause. When a warning is wrong, use `@SuppressWarnings` with the name of the check, and say why in a comment.

## Release

Only the maintainer releases.
A release publishes `net.exoego:keycloak-cross-realm-login` to Maven Central.

1. Make sure `main` is green.
2. Create a GitHub release with a new tag `vX.Y.Z`, for example `v1.2.3`. Create the tag from `main`.
3. Publish the release.

The workflow `Publish` starts when the release is published.
It stops when the tag is not of the form `vX.Y.Z`.
The version is the tag without the `v`.
The job `Check` runs `./gradlew check`.
Then the job `Publish` signs the jar and uploads it to the Central Portal.
The upload is released without a manual step.
The workflow does not use the build cache.

The job `Publish` runs in the GitHub environment `maven-central`.
Only tags `v*` can deploy to it.
The environment holds these secrets.

| Secret | Holds |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | The user name of a Central Portal user token |
| `MAVEN_CENTRAL_PASSWORD` | The password of the same user token |
| `SIGNING_KEY` | The private GPG key in ASCII armor, from `gpg --export-secret-keys --armor <key id>` |
| `SIGNING_KEY_PASSWORD` | The passphrase of the GPG key |
