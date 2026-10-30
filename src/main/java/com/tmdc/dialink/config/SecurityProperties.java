package com.tmdc.dialink.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Secrets bound from the environment ({@code JWT_SECRET}, {@code PHI_ENCRYPTION_KEY}).
 * Startup fails if either is missing. {@link #toString()} is overridden so the values
 * never reach logs or actuator output.
 * <p>
 * PHI key rotation (OPEN_QUESTIONS #4): {@code PHI_ENCRYPTION_KEY} is always the key for new
 * writes, numbered by {@code PHI_ENCRYPTION_KEY_VERSION} (default 1). {@code PHI_PREVIOUS_KEYS}
 * ({@code version:base64}, comma-separated) holds retired keys that are only used to read
 * until the re-encryption job has moved every value to the current key.
 */
@Validated
@ConfigurationProperties(prefix = "dialink.security")
public record SecurityProperties(
        @NotBlank String jwtSecret,
        @NotBlank String phiEncryptionKey,
        @Min(1) @Max(255) Integer phiEncryptionKeyVersion,
        String phiPreviousKeys
) {
    @Override
    public String toString() {
        return "SecurityProperties[jwtSecret=***, phiEncryptionKey=***, phiEncryptionKeyVersion="
                + phiEncryptionKeyVersion + ", phiPreviousKeys=***]";
    }
}
