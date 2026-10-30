package com.tmdc.dialink.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Boots the full application against a real PostgreSQL 18 container (never H2).
 * One container is shared across all test classes; secrets are random per JVM run.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

    /** Non-owner role the app uses in production; created by db/test-roles.sql. */
    public static final String APP_ROLE = "dialink_app";
    public static final String APP_ROLE_PASSWORD = "dialink_app_test_only";

    // Spring caches one context (and one 10-connection pool) per distinct test configuration,
    // which can exceed PostgreSQL's default of 100 connections over a full run.
    @ServiceConnection
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine")
            .withInitScript("db/test-roles.sql")
            .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=300");

    private static final String JWT_SECRET = randomBase64(64);
    private static final String PHI_KEY = randomBase64(32);

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void secrets(DynamicPropertyRegistry registry) {
        registry.add("dialink.security.jwt-secret", () -> JWT_SECRET);
        registry.add("dialink.security.phi-encryption-key", () -> PHI_KEY);
        registry.add("spring.flyway.placeholders.app_db_role", () -> APP_ROLE);
        // dev/prod disable in-app Flyway (CI migrates); tests still migrate their fresh container.
        registry.add("spring.flyway.enabled", () -> "true");
    }

    private static String randomBase64(int bytes) {
        byte[] buf = new byte[bytes];
        new SecureRandom().nextBytes(buf);
        return Base64.getEncoder().encodeToString(buf);
    }
}
