package com.tmdc.dialink.crypto;

import javax.crypto.SecretKey;
import java.util.SortedSet;

/**
 * Source of PHI encryption keys (spec 5.3). Entities and converters depend only on this,
 * so the environment-variable implementation can later be replaced by a KMS-backed one.
 */
public interface KeyProvider {

    /** Version written into new ciphertexts; 1 to 255. */
    int currentVersion();

    /** Every version this provider can decrypt, the current one included. */
    SortedSet<Integer> versions();

    /** The key for a version found in stored data. Throws if that version is unknown. */
    SecretKey key(int version);
}
