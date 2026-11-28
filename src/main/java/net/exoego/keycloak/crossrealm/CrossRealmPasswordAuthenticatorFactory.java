package net.exoego.keycloak.crossrealm;

import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.credential.PasswordCredentialModel;

public class CrossRealmPasswordAuthenticatorFactory extends SimpleAuthenticatorFactory {

    public static final String ID = "cross-realm-password";

    public CrossRealmPasswordAuthenticatorFactory() {
        super(new CrossRealmPasswordAuthenticator());
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getDisplayType() {
        return "Cross Realm Password Form";
    }

    @Override
    public String getReferenceCategory() {
        return PasswordCredentialModel.TYPE;
    }

    @Override
    public Requirement[] getRequirementChoices() {
        return REQUIREMENT_CHOICES;
    }

    @Override
    public String getHelpText() {
        return "Checks the username and the password, or a passkey, against the users of the home realms.";
    }
}
