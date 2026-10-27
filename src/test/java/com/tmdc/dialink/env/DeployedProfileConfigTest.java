package com.tmdc.dialink.env;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards settings that integration tests deliberately override, so a deployed
 * profile cannot silently regain owner-level DB access or mis-attribute client IPs.
 */
class DeployedProfileConfigTest {

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void deployedProfilesLeaveMigrationsToCi(String profile) throws IOException {
        assertThat(property(profile, "spring.flyway.enabled")).isEqualTo(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void deployedProfilesTrustTheProxyForClientIps(String profile) throws IOException {
        assertThat(property(profile, "server.forward-headers-strategy")).isEqualTo("framework");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void deployedProfilesDoNotConfigureFlywayOwnerCredentials(String profile) throws IOException {
        assertThat(property(profile, "spring.flyway.user")).isNull();
        assertThat(property(profile, "spring.flyway.password")).isNull();
    }

    private static Object property(String profile, String name) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load(profile, new ClassPathResource("application-" + profile + ".yml"));
        return sources.stream().map(s -> s.getProperty(name)).filter(v -> v != null).findFirst().orElse(null);
    }
}
