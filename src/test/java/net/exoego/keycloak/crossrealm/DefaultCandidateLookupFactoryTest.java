package net.exoego.keycloak.crossrealm;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import org.junit.jupiter.api.Test;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.provider.ProviderEventListener;
import org.keycloak.provider.Spi;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultCandidateLookupFactoryTest {

    @Test
    void isTheProviderDefault() {
        assertEquals("default", new DefaultCandidateLookupFactory().getId());
    }

    @Test
    void declaresTheSetting() {
        List<ProviderConfigProperty> properties = new DefaultCandidateLookupFactory().getConfigMetadata();

        assertEquals(1, properties.size());
        assertEquals("excluded-realm-ids", properties.get(0).getName());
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
