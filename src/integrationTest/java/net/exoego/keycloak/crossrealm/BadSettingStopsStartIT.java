package net.exoego.keycloak.crossrealm;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.ContainerLaunchException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.ToStringConsumer;
import org.testcontainers.containers.startupcheck.IndefiniteWaitOneShotStartupCheckStrategy;
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BadSettingStopsStartIT {

    @Test
    void keycloakDoesNotStartWithABadMaxCandidatesAndTheLogNamesTheSetting() {
        ToStringConsumer log = new ToStringConsumer();
        try (GenericContainer<?> keycloak = new GenericContainer<>(System.getProperty("keycloak.image"))
                .withCopyFileToContainer(MountableFile.forHostPath(System.getProperty("provider.jar")),
                        "/opt/keycloak/providers/cross-realm-login.jar")
                .withEnv("KC_SPI_CROSS_REALM_LOGIN__DEFAULT__MAX_CANDIDATES", "0")
                .withCommand("start-dev")
                .withLogConsumer(log)
                .withStartupCheckStrategy(new IndefiniteWaitOneShotStartupCheckStrategy())) {
            assertThrows(ContainerLaunchException.class, keycloak::start);

            String lines = log.toUtf8String();
            assertTrue(lines.contains("The setting max-candidates must be a whole number of 1 or more, but it is \"0\"."),
                    lines);
        }
    }
}
