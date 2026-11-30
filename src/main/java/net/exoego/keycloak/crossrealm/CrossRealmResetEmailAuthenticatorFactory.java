package net.exoego.keycloak.crossrealm;

import org.keycloak.models.AuthenticationExecutionModel.Requirement;

public class CrossRealmResetEmailAuthenticatorFactory extends SimpleAuthenticatorFactory {

    public static final String ID = "cross-realm-reset-email";

    private static final Requirement[] REQUIREMENTS = {Requirement.REQUIRED};

    public CrossRealmResetEmailAuthenticatorFactory() {
        super(new CrossRealmResetEmailAuthenticator());
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getDisplayType() {
        return "Cross Realm Reset Email";
    }

    @Override
    public String getReferenceCategory() {
        return null;
    }

    @Override
    public Requirement[] getRequirementChoices() {
        return REQUIREMENTS.clone();
    }

    @Override
    public String getHelpText() {
        return "Sends the reset password email of each home realm that has a user with the entered username or email. "
                + "It answers the same whether or not an email was sent.";
    }
}
