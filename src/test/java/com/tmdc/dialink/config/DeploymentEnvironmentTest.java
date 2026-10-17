package com.tmdc.dialink.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeploymentEnvironmentTest {

    @Test
    void resolvesEachDeploymentProfile() {
        assertThat(DeploymentEnvironment.from(env("local"))).isEqualTo(DeploymentEnvironment.LOCAL);
        assertThat(DeploymentEnvironment.from(env("dev"))).isEqualTo(DeploymentEnvironment.DEV);
        assertThat(DeploymentEnvironment.from(env("prod"))).isEqualTo(DeploymentEnvironment.PROD);
    }

    @Test
    void refusesToStartWithoutADeploymentProfile() {
        assertThatThrownBy(() -> DeploymentEnvironment.from(env()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_PROFILES_ACTIVE");
    }

    @Test
    void refusesConflictingDeploymentProfiles() {
        assertThatThrownBy(() -> DeploymentEnvironment.from(env("dev", "prod")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only one");
    }

    @Test
    void testProfileAloneIsAllowed() {
        assertThat(DeploymentEnvironment.from(env("test"))).isEqualTo(DeploymentEnvironment.TEST);
    }

    @Test
    void deploymentProfileWinsOverTest() {
        assertThat(DeploymentEnvironment.from(env("test", "prod"))).isEqualTo(DeploymentEnvironment.PROD);
    }

    private static MockEnvironment env(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }
}
