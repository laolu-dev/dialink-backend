package com.tmdc.dialink.config;

import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Which deployment the application is running as. Exactly one of the {@code local},
 * {@code dev} or {@code prod} profiles must be active, so a misconfigured deployment
 * fails at startup instead of silently running with the wrong settings.
 * The {@code test} profile may run without one (it behaves as {@link #TEST}).
 */
public enum DeploymentEnvironment {
    LOCAL, DEV, PROD, TEST;

    static final List<String> DEPLOYMENT_PROFILES = List.of("local", "dev", "prod");

    public static DeploymentEnvironment from(Environment environment) {
        List<String> active = Arrays.stream(environment.getActiveProfiles())
                .map(p -> p.toLowerCase(Locale.ROOT))
                .toList();
        List<String> deployment = active.stream().filter(DEPLOYMENT_PROFILES::contains).toList();

        if (deployment.size() > 1) {
            throw new IllegalStateException(
                    "Only one of the profiles " + DEPLOYMENT_PROFILES + " may be active, found " + deployment);
        }
        if (deployment.isEmpty()) {
            if (active.contains("test")) {
                return TEST;
            }
            throw new IllegalStateException(
                    "Set SPRING_PROFILES_ACTIVE to one of " + DEPLOYMENT_PROFILES + "; active profiles: " + active);
        }
        return valueOf(deployment.get(0).toUpperCase(Locale.ROOT));
    }
}
