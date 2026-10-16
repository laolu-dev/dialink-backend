package com.tmdc.dialink.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Secrets bound from the environment ({@code JWT_SECRET}, {@code PHI_ENCRYPTION_KEY}).
 * Startup fails if either is missing. {@link #toString()} is overridden so the values
 * never reach logs or actuator output.
 */
@Validated
@ConfigurationProperties(prefix = "dialink.security")
public record SecurityProperties(
        @NotBlank String jwtSecret,
        @NotBlank String phiEncryptionKey
) {
    @Override
    public String toString() {
        return "SecurityProperties[jwtSecret=***, phiEncryptionKey=***]";
    }
}
