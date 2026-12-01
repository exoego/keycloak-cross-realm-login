package net.exoego.keycloak.crossrealm;

import java.util.List;
import java.util.stream.Collectors;

import org.jboss.logging.Logger;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.provider.ProviderConfigurationBuilder;

public class DefaultCandidateLookupFactory implements CandidateLookupFactory {

    private static final Logger LOG = Logger.getLogger(DefaultCandidateLookupFactory.class);

    public static final String ID = "default";

    static final String EXCLUDED_REALM_IDS = "excluded-realm-ids";
    static final String MAX_CANDIDATES = "max-candidates";

    private Settings settings = Settings.of(null, null);

    public DefaultCandidateLookupFactory() {
    }

    @Override
    public CandidateLookup create(KeycloakSession session) {
        return new DefaultCandidateLookup(session, settings);
    }

    @Override
    public void init(Config.Scope config) {
        settings = Settings.of(config.get(EXCLUDED_REALM_IDS), config.get(MAX_CANDIDATES));
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {
        factory.register(event -> {
            if (event instanceof PostMigrationEvent) {
                try {
                    KeycloakModelUtils.runJobInTransaction(factory, this::warnAboutUnknownRealms);
                } catch (RuntimeException e) {
                    LOG.warn("The check of excluded-realm-ids failed.", e);
                }
            }
        });
    }

    private void warnAboutUnknownRealms(KeycloakSession session) {
        for (String id : settings.excludedRealmIds()) {
            if (session.realms().getRealm(id) == null) {
                LOG.warnf("The entry \"%s\" of excluded-realm-ids matches no realm. The setting takes realm IDs and not realm names.", visible(id));
            }
        }
    }

    static String visible(String entry) {
        return entry.codePoints()
                .mapToObj(c -> isHidden(c) ? String.format("<U+%04X>", c) : Character.toString(c))
                .collect(Collectors.joining());
    }

    private static boolean isHidden(int c) {
        return c != ' ' && (Character.isISOControl(c) || Character.isSpaceChar(c) || Character.getType(c) == Character.FORMAT);
    }

    @Override
    public void close() {
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public List<ProviderConfigProperty> getConfigMetadata() {
        return ProviderConfigurationBuilder.create()
                .property()
                .name(EXCLUDED_REALM_IDS)
                .type(ProviderConfigProperty.STRING_TYPE)
                .label("Excluded realm IDs")
                .helpText("IDs of realms that are never searched, separated by commas.")
                .add()
                .property()
                .name(MAX_CANDIDATES)
                .type(ProviderConfigProperty.STRING_TYPE)
                .label("Maximum candidates")
                .helpText("The most candidates that one identifier can have. A login with more candidates fails. The default is 10.")
                .defaultValue(Settings.DEFAULT_MAX_CANDIDATES)
                .add()
                .build();
    }
}
