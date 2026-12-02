package net.exoego.keycloak.crossrealm;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.UUID;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.Modification;
import com.unboundid.ldap.sdk.ModificationType;
import com.unboundid.ldif.LDIFException;

final class LdapDirectory implements AutoCloseable {

    static final String BASE_DN = "dc=example,dc=org";
    static final String ADMIN_DN = "cn=admin," + BASE_DN;
    static final String ADMIN_PASSWORD = "admin";

    private final int port;
    private final InMemoryDirectoryServer server;
    private ServerSocket hanging;

    LdapDirectory(int port) {
        this.port = port;
        try {
            InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE_DN);
            config.addAdditionalBindCredentials(ADMIN_DN, ADMIN_PASSWORD);
            config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", port));
            config.setSchema(null);
            server = new InMemoryDirectoryServer(config);
            server.add("dn: " + BASE_DN, "objectClass: top", "objectClass: domain", "dc: example");
            server.startListening();
        } catch (LDAPException | LDIFException e) {
            throw new IllegalStateException(e);
        }
    }

    String url() {
        return "ldap://host.testcontainers.internal:" + port;
    }

    String addBindUser(String password) {
        String dn = "cn=bind-" + UUID.randomUUID() + "," + BASE_DN;
        try {
            server.add("dn: " + dn, "objectClass: top", "objectClass: inetOrgPerson", "cn: bind", "sn: bind",
                    "userPassword: " + password);
        } catch (LDAPException | LDIFException e) {
            throw new IllegalStateException(e);
        }
        return dn;
    }

    Users newUsers() {
        String unit = "u" + UUID.randomUUID();
        try {
            server.add("dn: ou=" + unit + "," + BASE_DN, "objectClass: top", "objectClass: organizationalUnit",
                    "ou: " + unit);
        } catch (LDAPException | LDIFException e) {
            throw new IllegalStateException(e);
        }
        return new Users("ou=" + unit + "," + BASE_DN);
    }

    final class Users {

        private final String dn;

        private Users(String dn) {
            this.dn = dn;
        }

        String dn() {
            return dn;
        }

        String url() {
            return LdapDirectory.this.url();
        }

        void add(String uid, String mail, String password) {
            try {
                server.add("dn: uid=" + uid + "," + dn, "objectClass: top", "objectClass: inetOrgPerson",
                        "uid: " + uid, "cn: " + uid, "sn: " + uid, "mail: " + mail, "userPassword: " + password);
            } catch (LDAPException | LDIFException e) {
                throw new IllegalStateException(e);
            }
        }

        void replace(String uid, String attribute, String value) {
            try {
                server.modify("uid=" + uid + "," + dn, new Modification(ModificationType.REPLACE, attribute, value));
            } catch (LDAPException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    void stop() {
        server.shutDown(true);
    }

    void hang() {
        stop();
        try {
            hanging = new ServerSocket(port, 50);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        stop();
        if (hanging != null) {
            try {
                hanging.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
