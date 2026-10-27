package com.tmdc.dialink.crypto;

import com.tmdc.dialink.config.SecurityProperties;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

/**
 * Single AES-256 key from {@code PHI_ENCRYPTION_KEY} (base64, 32 bytes), as key version 1.
 * Startup fails on a malformed key rather than encrypting with something weaker.
 */
@Component
public class EnvironmentKeyProvider implements KeyProvider {

    static final int VERSION = 1;
    private static final int KEY_BYTES = 32;

    private final SecretKey key;

    public EnvironmentKeyProvider(SecurityProperties properties) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(properties.phiEncryptionKey().trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("PHI_ENCRYPTION_KEY must be base64");
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException("PHI_ENCRYPTION_KEY must decode to 32 bytes (AES-256), got " + raw.length);
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    @Override
    public int currentVersion() {
        return VERSION;
    }

    @Override
    public SecretKey key(int version) {
        if (version != VERSION) {
            throw new IllegalStateException("Unknown PHI key version " + version);
        }
        return key;
    }
}
