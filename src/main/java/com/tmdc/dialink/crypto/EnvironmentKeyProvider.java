package com.tmdc.dialink.crypto;

import com.tmdc.dialink.config.SecurityProperties;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * AES-256 keys from the environment: {@code PHI_ENCRYPTION_KEY} (base64, 32 bytes) as version
 * {@code PHI_ENCRYPTION_KEY_VERSION} (default 1) for new writes, plus read-only retired keys
 * from {@code PHI_PREVIOUS_KEYS} ({@code 1:base64,2:base64}) during a rotation.
 * Startup fails on a malformed key or a repeated version rather than encrypting with
 * something weaker or reading with the wrong key. Messages never contain key material.
 */
@Component
public class EnvironmentKeyProvider implements KeyProvider {

    static final int DEFAULT_VERSION = 1;
    private static final int KEY_BYTES = 32;

    private final int currentVersion;
    private final Map<Integer, SecretKey> keys = new HashMap<>();
    private final SortedSet<Integer> versions;

    public EnvironmentKeyProvider(SecurityProperties properties) {
        Integer version = properties.phiEncryptionKeyVersion();
        this.currentVersion = version == null ? DEFAULT_VERSION : checkVersion(version, "PHI_ENCRYPTION_KEY_VERSION");
        keys.put(currentVersion, aesKey(properties.phiEncryptionKey(), "PHI_ENCRYPTION_KEY"));

        String previous = properties.phiPreviousKeys();
        if (previous != null && !previous.isBlank()) {
            for (String entry : previous.split(",")) {
                addPrevious(entry.trim());
            }
        }
        this.versions = Collections.unmodifiableSortedSet(new TreeSet<>(keys.keySet()));
    }

    @Override
    public int currentVersion() {
        return currentVersion;
    }

    @Override
    public SortedSet<Integer> versions() {
        return versions;
    }

    @Override
    public SecretKey key(int version) {
        SecretKey key = keys.get(version);
        if (key == null) {
            throw new IllegalStateException("Unknown PHI key version " + version);
        }
        return key;
    }

    private void addPrevious(String entry) {
        int colon = entry.indexOf(':');
        if (colon < 1) {
            throw new IllegalStateException("PHI_PREVIOUS_KEYS entries must be version:base64");
        }
        int version;
        try {
            version = Integer.parseInt(entry.substring(0, colon).trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("PHI_PREVIOUS_KEYS entries must start with a version number");
        }
        checkVersion(version, "PHI_PREVIOUS_KEYS");
        if (keys.containsKey(version)) {
            throw new IllegalStateException("PHI key version " + version + " is configured twice");
        }
        keys.put(version, aesKey(entry.substring(colon + 1), "PHI_PREVIOUS_KEYS (version " + version + ")"));
    }

    private static int checkVersion(int version, String name) {
        if (version < 1 || version > 255) {
            throw new IllegalStateException(name + " versions must be 1 to 255, got " + version);
        }
        return version;
    }

    private static SecretKey aesKey(String base64, String name) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " must be base64");
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException(name + " must decode to 32 bytes (AES-256), got " + raw.length);
        }
        return new SecretKeySpec(raw, "AES");
    }
}
