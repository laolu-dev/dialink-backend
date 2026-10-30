package com.tmdc.dialink.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
            .withUserConfiguration(Config.class)
            // Mirrors application.yml: env placeholders with empty defaults.
            .withPropertyValues(
                    "dialink.security.jwt-secret=${JWT_SECRET_UNSET_FOR_TEST:}",
                    "dialink.security.phi-encryption-key=${PHI_KEY_UNSET_FOR_TEST:}");

    @Test
    void startupFailsWhenSecretsAreMissing() {
        runner.run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void startupSucceedsWhenSecretsArePresent() {
        runner.withPropertyValues(
                        "dialink.security.jwt-secret=x",
                        "dialink.security.phi-encryption-key=y")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void keyVersionMustBeOneTo255() {
        runner.withPropertyValues(
                        "dialink.security.jwt-secret=x",
                        "dialink.security.phi-encryption-key=y",
                        "dialink.security.phi-encryption-key-version=256")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void toStringNeverRevealsSecrets() {
        assertThat(new SecurityProperties("jwt-value", "phi-value", 2, "1:old-phi-value").toString())
                .doesNotContain("jwt-value", "phi-value", "old-phi-value");
    }

    @Configuration
    @EnableConfigurationProperties(SecurityProperties.class)
    static class Config {
    }
}
