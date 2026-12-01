package net.exoego.keycloak.crossrealm;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import org.junit.jupiter.api.Test;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.provider.ProviderEventListener;
import org.keycloak.provider.Spi;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultCandidateLookupFactoryTest {

    @Test
    void isTheProviderDefault() {
        assertEquals("default", new DefaultCandidateLookupFactory().getId());
    }

    @Test
    void declaresTheSetting() {
        List<ProviderConfigProperty> properties = new DefaultCandidateLookupFactory().getConfigMetadata();

        assertEquals(2, properties.size());
        assertEquals("excluded-realm-ids", properties.get(0).getName());
        assertEquals("max-candidates", properties.get(1).getName());
        assertEquals(10, properties.get(1).getDefaultValue());
    }

    @Test
    void stopsTheStartForABadMaximumOfCandidates() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new DefaultCandidateLookupFactory().init(scope("max-candidates", "0")));

        assertTrue(failure.getMessage().contains("max-candidates"), failure.getMessage());
    }

    @Test
    void startsWithAGoodMaximumOfCandidates() {
        assertDoesNotThrow(() -> new DefaultCandidateLookupFactory().init(scope("max-candidates", "3")));
    }

    private static Config.Scope scope(String key, String value) {
        return (Config.Scope) Proxy.newProxyInstance(Config.Scope.class.getClassLoader(),
                new Class<?>[] {Config.Scope.class},
                (proxy, method, args) -> method.getName().equals("get") && args.length == 1 && key.equals(args[0])
                        ? value : null);
    }

    @Test
    void isRegisteredForServiceLoader() {
        assertTrue(ServiceLoader.load(Spi.class).stream()
                .anyMatch(spi -> spi.get().getName().equals("cross-realm-login")));
        assertTrue(ServiceLoader.load(CandidateLookupFactory.class).stream()
                .anyMatch(factory -> factory.get() instanceof DefaultCandidateLookupFactory));
    }

    @Test
    void keepsTheStartGoingWhenTheCheckFails() {
        IllegalStateException failure = new IllegalStateException("no session");
        failure.setStackTrace(new StackTraceElement[0]);
        List<ProviderEventListener> listeners = new ArrayList<>();
        KeycloakSessionFactory sessions = (KeycloakSessionFactory) Proxy.newProxyInstance(
                KeycloakSessionFactory.class.getClassLoader(), new Class<?>[] {KeycloakSessionFactory.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("register")) {
                        listeners.add((ProviderEventListener) args[0]);
                        return null;
                    }
                    throw failure;
                });
        new DefaultCandidateLookupFactory().postInit(sessions);

        assertDoesNotThrow(() -> listeners.get(0).onEvent(new PostMigrationEvent(sessions)));
    }

    @Test
    void showsTheHiddenCharactersOfAnEntry() {
        assertEquals("5f0c<U+200B>", DefaultCandidateLookupFactory.visible("5f0c\u200b"));
        assertEquals("a<U+00A0>b<U+000A>", DefaultCandidateLookupFactory.visible("a\u00a0b\n"));
    }

    @Test
    void keepsTheVisibleCharactersOfAnEntry() {
        assertEquals("home a", DefaultCandidateLookupFactory.visible("home a"));
        assertEquals("\u30db\u30fc\u30e0", DefaultCandidateLookupFactory.visible("\u30db\u30fc\u30e0"));
    }
}
