package net.exoego.keycloak.crossrealm;

import org.keycloak.models.AuthenticationExecutionModel.Requirement;

public class CrossRealmLinkAuthenticatorFactory extends SimpleAuthenticatorFactory {

    public static final String ID = "cross-realm-link";

    private static final Requirement[] REQUIREMENTS = {Requirement.REQUIRED, Requirement.DISABLED};

    public CrossRealmLinkAuthenticatorFactory() {
        super(new CrossRealmLinkAuthenticator());
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getDisplayType() {
        return "Cross Realm Link";
    }

    @Override
    public String getReferenceCategory() {
        return "crossRealmLink";
    }

    @Override
    public Requirement[] getRequirementChoices() {
        return REQUIREMENTS.clone();
    }

    @Override
    public String getHelpText() {
        return "Links the identity of the entry realm to the user of this realm that it names. It creates no user. "
                + "It also records whether the person used a password or a passkey at the entry realm.";
    }
}
