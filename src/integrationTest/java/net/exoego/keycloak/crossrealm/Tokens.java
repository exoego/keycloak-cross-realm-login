package net.exoego.keycloak.crossrealm;

record Tokens(IdToken idToken, IdToken accessToken, String rawIdToken) {
}
