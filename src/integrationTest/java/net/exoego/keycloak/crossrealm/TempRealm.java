package net.exoego.keycloak.crossrealm;

import org.keycloak.representations.idm.RealmRepresentation;

final class TempRealm extends TempRealmBase {

    TempRealm() {
        super("tmp-", enabledRealm());
    }

    private TempRealm(String prefix, RealmRepresentation rep) {
        super(prefix, rep);
    }

    static TempRealm withPrefix(String prefix) {
        return new TempRealm(prefix, enabledRealm());
    }

    TempRealm(String id) {
        super("tmp-", enabledRealm(id));
    }

    private static RealmRepresentation enabledRealm() {
        return enabledRealm(null);
    }

    private static RealmRepresentation enabledRealm(String id) {
        RealmRepresentation rep = new RealmRepresentation();
        rep.setId(id);
        rep.setEnabled(true);
        return rep;
    }
}
