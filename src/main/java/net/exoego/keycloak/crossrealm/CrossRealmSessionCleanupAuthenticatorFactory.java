package net.exoego.keycloak.crossrealm;

import java.util.List;

import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.provider.ProviderConfigurationBuilder;

public class CrossRealmSessionCleanupAuthenticatorFactory extends SimpleAuthenticatorFactory {

    public static final String ID = "cross-realm-session-cleanup";

    static final String REQUIRE_SECOND_FACTOR_STEP = "require-second-factor-step";

    private static final Requirement[] REQUIREMENTS = {Requirement.REQUIRED, Requirement.DISABLED};

    public CrossRealmSessionCleanupAuthenticatorFactory() {
        super(new CrossRealmSessionCleanupAuthenticator());
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getDisplayType() {
        return "Cross Realm Session Cleanup";
    }

    @Override
    public String getReferenceCategory() {
        return "crossRealmSessionCleanup";
    }

    @Override
    public Requirement[] getRequirementChoices() {
        return REQUIREMENTS.clone();
    }

    @Override
    public String getHelpText() {
        return "Removes the session of the entry realm after the broker login. It acts only for a user of a cross-realm-users component. "
                + "It also records whether the person used a password or a passkey at the entry realm.";
    }

    @Override
    public boolean isConfigurable() {
        return true;
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return ProviderConfigurationBuilder.create()
                .property()
                .name(REQUIRE_SECOND_FACTOR_STEP)
                .type(ProviderConfigProperty.BOOLEAN_TYPE)
                .label("Require a second factor step")
                .helpText("Stop the login when the browser flow of the realm has a second factor step "
                        + "and this flow has none. Turn it off for a realm that wants a second factor only in the browser flow.")
                .defaultValue(true)
                .add()
                .build();
    }
}
