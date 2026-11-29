package net.exoego.keycloak.crossrealm;

import org.keycloak.models.AuthenticationExecutionModel.Requirement;

public class CrossRealmSessionCleanupAuthenticatorFactory extends SimpleAuthenticatorFactory {

    public static final String ID = "cross-realm-session-cleanup";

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
}
