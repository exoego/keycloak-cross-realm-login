package net.exoego.keycloak.crossrealm;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.ws.rs.core.Response;

import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.resource.AuthenticationManagementResource;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.AuthenticationExecutionInfoRepresentation;
import org.keycloak.representations.idm.AuthenticationFlowRepresentation;
import org.keycloak.representations.idm.AuthenticatorConfigRepresentation;
import org.keycloak.common.util.MultivaluedHashMap;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ComponentRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.EventRepresentation;
import org.keycloak.representations.idm.FederatedIdentityRepresentation;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.IdentityProviderMapperRepresentation;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.keycloak.representations.idm.OrganizationDomainRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.PartialImportRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import static net.exoego.keycloak.crossrealm.KeycloakEnvironment.ADMIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

abstract class TempRealmBase implements AutoCloseable {

    private final String name;
    private final RealmResource realm;

    TempRealmBase(String prefix, RealmRepresentation rep) {
        name = prefix + UUID.randomUUID();
        rep.setRealm(name);
        SharedRealmKeys.addTo(rep);
        ADMIN.realms().create(rep);
        realm = ADMIN.realm(name);
    }

    final String name() {
        return name;
    }

    final String id() {
        return realm.toRepresentation().getId();
    }

    final RealmResource resource() {
        return realm;
    }

    final void setDisplayName(String displayName) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setDisplayName(displayName);
        realm.update(rep);
    }

    final void setLoginTheme(String theme) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setLoginTheme(theme);
        realm.update(rep);
    }

    final void setFrontendUrl(String url) {
        RealmRepresentation rep = realm.toRepresentation();
        Map<String, String> attributes = new HashMap<>(rep.getAttributesOrEmpty());
        attributes.put("frontendUrl", url);
        rep.setAttributes(attributes);
        realm.update(rep);
    }

    final void disable() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setEnabled(false);
        realm.update(rep);
    }

    final void protectFromBruteForce(int failureFactor) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setBruteForceProtected(true);
        rep.setFailureFactor(failureFactor);
        rep.setQuickLoginCheckMilliSeconds(0L);
        realm.update(rep);
    }

    final void setPasswordPolicy(String policy) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setPasswordPolicy(policy);
        realm.update(rep);
    }

    final void useSmtp(String host, String port) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setSmtpServer(Map.of("host", host, "port", port, "from", "noreply@example.com"));
        realm.update(rep);
    }

    final void setPasswordResetAllowed(boolean allowed) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setResetPasswordAllowed(allowed);
        realm.update(rep);
    }

    final void addResetCredentialsFlow(String alias, String authenticator) {
        addFlow(alias, authenticator);
        RealmRepresentation rep = realm.toRepresentation();
        rep.setResetCredentialsFlow(alias);
        realm.update(rep);
    }

    final void allowOtpCodeReuse() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setOtpPolicyCodeReusable(true);
        realm.update(rep);
    }

    final void addPublicClient(String clientId) {
        ClientRepresentation client = new ClientRepresentation();
        client.setClientId(clientId);
        client.setPublicClient(true);
        client.setRedirectUris(List.of(Browser.REDIRECT_URI));
        try (Response response = realm.clients().create(client)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void addConfidentialClient(String clientId, String secret, List<String> redirectUris) {
        ClientRepresentation client = new ClientRepresentation();
        client.setClientId(clientId);
        client.setPublicClient(false);
        client.setSecret(secret);
        client.setRedirectUris(redirectUris);
        try (Response response = realm.clients().create(client)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void overrideBrowserFlow(String clientId, String flowAlias) {
        String flowId = realm.flows().getFlows().stream()
                .filter(flow -> flowAlias.equals(flow.getAlias()))
                .findFirst().orElseThrow().getId();
        ClientRepresentation client = realm.clients().findByClientId(clientId).get(0);
        client.setAuthenticationFlowBindingOverrides(Map.of("browser", flowId));
        realm.clients().get(client.getId()).update(client);
    }

    final void addFirstBrokerLoginFlow(String alias, String authenticator) {
        addFlow(alias, authenticator);
    }

    final void addPostBrokerLoginFlow(String alias, String authenticator, int times) {
        addPostBrokerLoginFlowWithoutOtp(alias, authenticator, times);
        addOtpSubflow(alias, false);
    }

    final void addPostBrokerLoginFlowWithoutOtp(String alias, String authenticator, int times) {
        addFlow(alias, Collections.nCopies(times, authenticator).toArray(String[]::new));
    }

    final void addOtpSubflow(String flowAlias, boolean skipForPasskey) {
        String subflow = flowAlias + "-otp";
        AuthenticationManagementResource flows = realm.flows();
        flows.addExecutionFlow(flowAlias,
                Map.of("alias", subflow, "type", "basic-flow", "provider", "basic-flow", "description", ""));
        flows.addExecution(subflow, Map.of("provider", "conditional-user-configured"));
        if (skipForPasskey) {
            flows.addExecution(subflow, Map.of("provider", "conditional-credential"));
        }
        flows.addExecution(subflow, Map.of("provider", "auth-otp-form"));
        for (AuthenticationExecutionInfoRepresentation execution : flows.getExecutions(flowAlias)) {
            if (subflow.equals(execution.getDisplayName())) {
                execution.setRequirement("CONDITIONAL");
                flows.updateExecutions(flowAlias, execution);
            }
        }
        for (AuthenticationExecutionInfoRepresentation execution : flows.getExecutions(subflow)) {
            execution.setRequirement("REQUIRED");
            flows.updateExecutions(subflow, execution);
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

    final void turnOffSecondFactorCheck(String flowAlias) {
        AuthenticatorConfigRepresentation config = new AuthenticatorConfigRepresentation();
        config.setAlias("no-second-factor-check-" + UUID.randomUUID());
        config.setConfig(Map.of("require-second-factor-step", "false"));
        AuthenticationExecutionInfoRepresentation cleanup = realm.flows().getExecutions(flowAlias).stream()
                .filter(execution -> "cross-realm-session-cleanup".equals(execution.getProviderId()))
                .findFirst().orElseThrow();
        try (Response response = realm.flows().newExecutionConfig(cleanup.getId(), config)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void disableBrowserFlowStep(String displayName) {
        for (AuthenticationExecutionInfoRepresentation execution : realm.flows().getExecutions("browser")) {
            if (displayName.equals(execution.getDisplayName())) {
                execution.setRequirement("DISABLED");
                realm.flows().updateExecutions("browser", execution);
            }
        }
    }

    final void setPostBrokerLoginFlow(String providerAlias, String flowAlias) {
        IdentityProviderRepresentation provider = realm.identityProviders().get(providerAlias).toRepresentation();
        provider.setPostBrokerLoginFlowAlias(flowAlias);
        realm.identityProviders().get(providerAlias).update(provider);
    }

    final void addUsernameTemplateMapper(String providerAlias, String template) {
        IdentityProviderMapperRepresentation mapper = new IdentityProviderMapperRepresentation();
        mapper.setName("username-template-" + UUID.randomUUID());
        mapper.setIdentityProviderAlias(providerAlias);
        mapper.setIdentityProviderMapper("oidc-username-idp-mapper");
        mapper.setConfig(Map.of("template", template, "target", "LOCAL", "syncMode", "INHERIT"));
        try (Response response = realm.identityProviders().get(providerAlias).addMapper(mapper)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void setIdentityProviderScope(String providerAlias, String scope) {
        IdentityProviderRepresentation provider = realm.identityProviders().get(providerAlias).toRepresentation();
        provider.getConfig().put("defaultScope", scope);
        realm.identityProviders().get(providerAlias).update(provider);
    }

    final void addFederatedIdentity(String userId, String providerAlias, String subject) {
        FederatedIdentityRepresentation link = new FederatedIdentityRepresentation();
        link.setIdentityProvider(providerAlias);
        link.setUserId(subject);
        link.setUserName(subject);
        try (Response response = realm.users().get(userId).addFederatedIdentity(providerAlias, link)) {
            assertEquals(204, response.getStatus(), response.readEntity(String.class));
        }
    }

    private void addFlow(String alias, String... authenticators) {
        AuthenticationFlowRepresentation flow = new AuthenticationFlowRepresentation();
        flow.setAlias(alias);
        flow.setProviderId("basic-flow");
        flow.setTopLevel(true);
        flow.setBuiltIn(false);
        try (Response response = realm.flows().createFlow(flow)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
        for (String authenticator : authenticators) {
            realm.flows().addExecution(alias, Map.of("provider", authenticator));
        }
        for (AuthenticationExecutionInfoRepresentation execution : realm.flows().getExecutions(alias)) {
            execution.setRequirement("REQUIRED");
            realm.flows().updateExecutions(alias, execution);
        }
    }

    final void addOpenIdProvider(String alias, String entryRealm, String clientId, String secret, String flowAlias) {
        String browserBase = KeycloakEnvironment.realmUrl(entryRealm) + "/protocol/openid-connect";
        String serverBase = KeycloakEnvironment.INTERNAL_URL + "/realms/" + entryRealm + "/protocol/openid-connect";
        IdentityProviderRepresentation provider = new IdentityProviderRepresentation();
        provider.setAlias(alias);
        provider.setProviderId("oidc");
        provider.setEnabled(true);
        provider.setFirstBrokerLoginFlowAlias(flowAlias);
        provider.setConfig(Map.of(
                "authorizationUrl", browserBase + "/auth",
                "tokenUrl", serverBase + "/token",
                "jwksUrl", serverBase + "/certs",
                "useJwksUrl", "true",
                "validateSignature", "true",
                "clientAuthMethod", "client_secret_post",
                "clientId", clientId,
                "clientSecret", secret,
                "defaultScope", "openid"));
        try (Response response = realm.identityProviders().create(provider)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void addOpenIdProviderWithoutSignature(String alias, String authorizationUrl, String tokenUrl,
            String clientId, String flowAlias) {
        IdentityProviderRepresentation provider = new IdentityProviderRepresentation();
        provider.setAlias(alias);
        provider.setProviderId("oidc");
        provider.setEnabled(true);
        provider.setFirstBrokerLoginFlowAlias(flowAlias);
        provider.setConfig(Map.of(
                "authorizationUrl", authorizationUrl,
                "tokenUrl", tokenUrl,
                "validateSignature", "false",
                "clientAuthMethod", "client_secret_post",
                "clientId", clientId,
                "clientSecret", "not-used",
                "defaultScope", "openid"));
        try (Response response = realm.identityProviders().create(provider)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void addOAuth2Provider(String alias, String entryRealm, String clientId, String secret, String flowAlias) {
        String browserBase = KeycloakEnvironment.realmUrl(entryRealm) + "/protocol/openid-connect";
        String serverBase = KeycloakEnvironment.INTERNAL_URL + "/realms/" + entryRealm + "/protocol/openid-connect";
        IdentityProviderRepresentation provider = new IdentityProviderRepresentation();
        provider.setAlias(alias);
        provider.setProviderId("oauth2");
        provider.setEnabled(true);
        provider.setFirstBrokerLoginFlowAlias(flowAlias);
        provider.setConfig(Map.of(
                "authorizationUrl", browserBase + "/auth",
                "tokenUrl", serverBase + "/token",
                "userInfoUrl", serverBase + "/userinfo",
                "clientAuthMethod", "client_secret_post",
                "clientId", clientId,
                "clientSecret", secret,
                "defaultScope", "openid"));
        try (Response response = realm.identityProviders().create(provider)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final String brokerEndpoint(String alias) {
        return KeycloakEnvironment.realmUrl(name) + "/broker/" + alias + "/endpoint";
    }

    final void addUserAttributeMapper(String clientId, String userAttribute, String claimName) {
        addMapper(clientId, claimName, "oidc-usermodel-attribute-mapper", Map.of(
                "user.attribute", userAttribute,
                "claim.name", claimName,
                "jsonType.label", "String",
                "id.token.claim", "true",
                "access.token.claim", "false"));
    }

    final void addHardcodedClaimMapper(String clientId, String claimName, String value) {
        addMapper(clientId, claimName, "oidc-hardcoded-claim-mapper", Map.of(
                "claim.name", claimName,
                "claim.value", value,
                "jsonType.label", "String",
                "id.token.claim", "true",
                "access.token.claim", "false"));
    }

    final void addGroupMembershipMapper(String clientId, String claimName) {
        addMapper(clientId, claimName, "oidc-group-membership-mapper", Map.of(
                "claim.name", claimName,
                "full.path", "false",
                "id.token.claim", "true",
                "access.token.claim", "true"));
    }

    private void addMapper(String clientId, String name, String type, Map<String, String> config) {
        String id = realm.clients().findByClientId(clientId).get(0).getId();
        ProtocolMapperRepresentation mapper = new ProtocolMapperRepresentation();
        mapper.setName(name);
        mapper.setProtocol("openid-connect");
        mapper.setProtocolMapper(type);
        mapper.setConfig(config);
        try (Response response = realm.clients().get(id).getProtocolMappers().createMapper(mapper)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void giveRealmRole(String userId, String roleName) {
        RoleRepresentation role = new RoleRepresentation();
        role.setName(roleName);
        realm.roles().create(role);
        realm.users().get(userId).roles().realmLevel().add(List.of(realm.roles().get(roleName).toRepresentation()));
    }

    final void addToGroup(String userId, String groupName) {
        GroupRepresentation group = new GroupRepresentation();
        group.setName(groupName);
        try (Response response = realm.groups().add(group)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            realm.users().get(userId).joinGroup(CreatedResponseUtil.getCreatedId(response));
        }
    }

    final void allowPasskeys() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setWebAuthnPolicyPasswordlessPasskeysEnabled(true);
        rep.setWebAuthnPolicyPasswordlessMediation("none");
        realm.update(rep);
    }

    final void forbidPasskeys() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setWebAuthnPolicyPasswordlessPasskeysEnabled(false);
        realm.update(rep);
    }

    final void useBrowserFlowWithPasswordlessStep(String stepRequirement, String subflowRequirement) {
        String alias = addFlowWithPasswordlessStep(stepRequirement, subflowRequirement);
        RealmRepresentation rep = realm.toRepresentation();
        rep.setBrowserFlow(alias);
        realm.update(rep);
    }

    final void overrideBrowserFlowWithPasswordlessStep(String clientId, String stepRequirement,
            String subflowRequirement) {
        overrideBrowserFlow(clientId, addFlowWithPasswordlessStep(stepRequirement, subflowRequirement));
    }

    private String addFlowWithPasswordlessStep(String stepRequirement, String subflowRequirement) {
        String alias = "browser-with-passkey-step";
        String subflow = "passkey-subflow";
        AuthenticationFlowRepresentation flow = new AuthenticationFlowRepresentation();
        flow.setAlias(alias);
        flow.setProviderId("basic-flow");
        flow.setTopLevel(true);
        flow.setBuiltIn(false);
        try (Response response = realm.flows().createFlow(flow)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
        String parent = alias;
        if (subflowRequirement != null) {
            realm.flows().addExecutionFlow(alias,
                    Map.of("alias", subflow, "type", "basic-flow", "provider", "basic-flow", "description", ""));
            parent = subflow;
        }
        realm.flows().addExecution(parent, Map.of("provider", "webauthn-authenticator-passwordless"));
        if (subflowRequirement != null) {
            AuthenticationExecutionInfoRepresentation execution = realm.flows().getExecutions(alias).get(0);
            execution.setRequirement(subflowRequirement);
            realm.flows().updateExecutions(alias, execution);
        }
        for (AuthenticationExecutionInfoRepresentation execution : realm.flows().getExecutions(parent)) {
            execution.setRequirement(stepRequirement);
            realm.flows().updateExecutions(parent, execution);
        }
        return alias;
    }

    final void setPasskeyUserVerification(String requirement) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setWebAuthnPolicyPasswordlessUserVerificationRequirement(requirement);
        realm.update(rep);
    }

    final void setPasskeyRelyingPartyId(String rpId) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setWebAuthnPolicyPasswordlessRpId(rpId);
        realm.update(rep);
    }

    final void setName(String userId, String firstName, String lastName) {
        UserRepresentation user = realm.users().get(userId).toRepresentation();
        user.setFirstName(firstName);
        user.setLastName(lastName);
        realm.users().get(userId).update(user);
    }

    final void requireAction(String userId, String action) {
        UserRepresentation user = realm.users().get(userId).toRepresentation();
        user.setRequiredActions(List.of(action));
        realm.users().get(userId).update(user);
    }

    final void lockOutPermanently() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setPermanentLockout(true);
        rep.setMaxTemporaryLockouts(0);
        realm.update(rep);
    }

    final void enableEvents() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setEventsEnabled(true);
        realm.update(rep);
    }

    final int numFailures(String userId) {
        return (Integer) realm.attackDetection().bruteForceUserStatus(userId).get("numFailures");
    }

    final boolean isLockedOut(String userId) {
        return (Boolean) realm.attackDetection().bruteForceUserStatus(userId).get("disabled");
    }

    final List<EventRepresentation> loginErrors(String userId) {
        return realm.getEvents(List.of("LOGIN_ERROR"), null, userId, null, null, null, null, null);
    }

    final List<EventRepresentation> events(String type, String userId) {
        return realm.getEvents(List.of(type), null, userId, null, null, null, null, null);
    }

    final void disableUser(String userId) {
        UserRepresentation user = realm.users().get(userId).toRepresentation();
        user.setEnabled(false);
        realm.users().get(userId).update(user);
    }

    final void importUserWithId(String id, String username) {
        importUserWithId(id, username, null);
    }

    final void importUserWithId(String id, String username, String password) {
        UserRepresentation user = new UserRepresentation();
        user.setId(id);
        user.setUsername(username);
        user.setEnabled(true);
        if (password != null) {
            user.setCredentials(List.of(passwordOf(password)));
        }
        PartialImportRepresentation imported = new PartialImportRepresentation();
        imported.setUsers(List.of(user));
        imported.setIfResourceExists("FAIL");
        try (Response response = realm.partialImport(imported)) {
            assertEquals(200, response.getStatus(), response.readEntity(String.class));
        }
    }

    final String addLdapFederation(LdapDirectory.Users users) {
        return addLdapFederation(users, LdapDirectory.ADMIN_DN, LdapDirectory.ADMIN_PASSWORD);
    }

    final String addLdapFederation(LdapDirectory.Users users, String bindDn, String bindCredential) {
        MultivaluedHashMap<String, String> config = new MultivaluedHashMap<>();
        config.putSingle("vendor", "other");
        config.putSingle("connectionUrl", users.url());
        config.putSingle("connectionTimeout", "2000");
        config.putSingle("readTimeout", "2000");
        config.putSingle("authType", "simple");
        config.putSingle("bindDn", bindDn);
        config.putSingle("bindCredential", bindCredential);
        config.putSingle("usersDn", users.dn());
        config.putSingle("usernameLDAPAttribute", "uid");
        config.putSingle("rdnLDAPAttribute", "uid");
        config.putSingle("uuidLDAPAttribute", "entryUUID");
        config.putSingle("userObjectClasses", "inetOrgPerson");
        config.putSingle("editMode", "READ_ONLY");
        config.putSingle("importEnabled", "true");
        config.putSingle("trustEmail", "true");
        config.putSingle("searchScope", "1");
        config.putSingle("cachePolicy", "NO_CACHE");
        ComponentRepresentation component = new ComponentRepresentation();
        component.setName("ldap");
        component.setProviderId("ldap");
        component.setProviderType("org.keycloak.storage.UserStorageProvider");
        component.setParentId(id());
        component.setConfig(config);
        try (Response response = realm.components().add(component)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    final void mapEmailVerifiedFromLdap(String ldapComponentId, String ldapAttribute) {
        MultivaluedHashMap<String, String> config = new MultivaluedHashMap<>();
        config.putSingle("user.model.attribute", "emailVerified");
        config.putSingle("ldap.attribute", ldapAttribute);
        config.putSingle("read.only", "true");
        config.putSingle("always.read.value.from.ldap", "true");
        config.putSingle("is.mandatory.in.ldap", "false");
        ComponentRepresentation mapper = new ComponentRepresentation();
        mapper.setName("email verified");
        mapper.setProviderId("user-attribute-ldap-mapper");
        mapper.setProviderType("org.keycloak.storage.ldap.mappers.LDAPStorageMapper");
        mapper.setParentId(ldapComponentId);
        mapper.setConfig(config);
        try (Response response = realm.components().add(mapper)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
        }
    }

    final void importLdapUsers(String ldapComponentId) {
        realm.userStorage().syncUsers(ldapComponentId, "triggerFullSync");
    }

    final String addUser(String username, String password, boolean enabled) {
        return addUser(username, username + "@" + name + ".example", true, password, enabled);
    }

    final String addUser(String username, String email, boolean emailVerified, String password) {
        return addUser(username, email, emailVerified, password, true);
    }

    private String addUser(String username, String email, boolean emailVerified, String password, boolean enabled) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(email);
        user.setEmailVerified(emailVerified);
        user.setEnabled(enabled);
        user.setCredentials(List.of(passwordOf(password)));
        try (Response response = realm.users().create(user)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    final String addUserWithoutPassword(String username) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(username + "@" + name + ".example");
        user.setEmailVerified(true);
        user.setEnabled(true);
        try (Response response = realm.users().create(user)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    final String addUserWithOtp(String username, String password, String secret) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(username + "@" + name + ".example");
        user.setEmailVerified(true);
        user.setEnabled(true);
        user.setFirstName("Second");
        user.setLastName("Factor");
        CredentialRepresentation otp = new CredentialRepresentation();
        otp.setType(CredentialRepresentation.TOTP);
        otp.setSecretData("{\"value\":\"" + secret + "\"}");
        otp.setCredentialData("{\"subType\":\"totp\",\"digits\":6,\"period\":30,\"algorithm\":\"HmacSHA1\"}");
        user.setCredentials(List.of(passwordOf(password), otp));
        try (Response response = realm.users().create(user)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    final String addServiceAccount(String clientId, String email) {
        ClientRepresentation client = new ClientRepresentation();
        client.setClientId(clientId);
        client.setPublicClient(false);
        client.setServiceAccountsEnabled(true);
        String id;
        try (Response response = realm.clients().create(client)) {
            assertEquals(201, response.getStatus(), response.readEntity(String.class));
            id = CreatedResponseUtil.getCreatedId(response);
        }
        UserRepresentation account = realm.clients().get(id).getServiceAccountUser();
        account.setEmail(email);
        account.setEmailVerified(true);
        realm.users().get(account.getId()).update(account);
        return account.getId();
    }

    final void allowLoginWithEmail() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setLoginWithEmailAllowed(true);
        rep.setDuplicateEmailsAllowed(false);
        realm.update(rep);
        assertTrue(realm.toRepresentation().isLoginWithEmailAllowed());
    }

    final void forbidLoginWithEmail() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setLoginWithEmailAllowed(false);
        realm.update(rep);
    }

    final void allowDuplicateEmails() {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setLoginWithEmailAllowed(false);
        rep.setDuplicateEmailsAllowed(true);
        realm.update(rep);
    }

    private static CredentialRepresentation passwordOf(String value) {
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(value);
        credential.setTemporary(false);
        return credential;
    }

    final String addOrganization(String alias, String domain) {
        RealmRepresentation rep = realm.toRepresentation();
        rep.setOrganizationsEnabled(true);
        realm.update(rep);
        OrganizationRepresentation organization = new OrganizationRepresentation();
        organization.setName(alias);
        organization.setAlias(alias);
        organization.addDomain(new OrganizationDomainRepresentation(domain));
        try (Response response = realm.organizations().create(organization)) {
            return CreatedResponseUtil.getCreatedId(response);
        }
    }

    @Override
    public void close() {
        disable();
    }
}
