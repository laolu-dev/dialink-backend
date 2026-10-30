package com.tmdc.dialink.crypto;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * AES-256-GCM for PHI columns (spec 5.3). Stored layout:
 * {@code key version (1 byte) || nonce (12 bytes) || ciphertext || tag (16 bytes)}.
 * A fresh random nonce per value means equal plaintexts never produce equal ciphertexts.
 * Exceptions never carry plaintext or ciphertext.
 */
@Component
public class PhiCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MIN_LENGTH = 1 + NONCE_BYTES + TAG_BITS / 8;

    private final KeyProvider keys;
    private final SecureRandom random = new SecureRandom();

    public PhiCipher(KeyProvider keys) {
        this.keys = keys;
    }

    public byte[] encrypt(byte[] plaintext) {
        int version = keys.currentVersion();
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.key(version), new GCMParameterSpec(TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plaintext);
            return ByteBuffer.allocate(1 + NONCE_BYTES + sealed.length)
                    .put((byte) version).put(nonce).put(sealed).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PHI encryption failed", e);
        }
    }

    /** The key version a stored value was written with. */
    public static int versionOf(byte[] stored) {
        if (stored.length < MIN_LENGTH) {
            throw new IllegalStateException("PHI value is too short to be a ciphertext");
        }
        return Byte.toUnsignedInt(stored[0]);
    }

    /** Decrypts with the value's own key and encrypts again with the current key (key rotation). */
    public byte[] reencrypt(byte[] stored) {
        byte[] plaintext = decrypt(stored);
        try {
            return encrypt(plaintext);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    public byte[] decrypt(byte[] stored) {
        int version = versionOf(stored);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keys.key(version), new GCMParameterSpec(TAG_BITS, stored, 1, NONCE_BYTES));
            return cipher.doFinal(stored, 1 + NONCE_BYTES, stored.length - 1 - NONCE_BYTES);
        } catch (GeneralSecurityException e) {
            // Wrong key or tampered data: GCM authentication failed. No data in the message.
            throw new IllegalStateException("PHI decryption failed (key version " + version + ")");
        }
    }
}
