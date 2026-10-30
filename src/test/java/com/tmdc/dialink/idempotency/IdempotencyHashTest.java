package com.tmdc.dialink.idempotency;

import com.tmdc.dialink.config.SecurityProperties;
import com.tmdc.dialink.crypto.EnvironmentKeyProvider;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** Request hashes are keyed by the PHI key, so a key rotation must not break retries in flight. */
class IdempotencyHashTest {

    private static final String REQUEST = "POST /api/v1/appointments\nprovider\n2026-11-02T09:00:00Z\npatient\nheadache";

    private final String oldKey = randomKey();

    @Test
    void hashFromBeforeARotationStillMatchesAfterIt() {
        String stored = service(oldKey, 1, null).requestHash(1, REQUEST);

        IdempotencyService rotated = service(randomKey(), 2, "1:" + oldKey);

        assertThat(rotated.matchesAnyKey(stored, REQUEST)).isTrue();
        assertThat(rotated.matchesAnyKey(stored, REQUEST + " and fever")).isFalse();
    }

    @Test
    void hashFromARemovedKeyNoLongerMatches() {
        String stored = service(oldKey, 1, null).requestHash(1, REQUEST);

        assertThat(service(randomKey(), 2, null).matchesAnyKey(stored, REQUEST)).isFalse();
    }

    @Test
    void hashIsKeyedAndNeverThePlainRequest() {
        IdempotencyService service = service(oldKey, 1, null);

        assertThat(service.requestHash(1, REQUEST)).hasSize(64).doesNotContain("headache");
        assertThat(service.requestHash(1, REQUEST)).isNotEqualTo(service(randomKey(), 1, null).requestHash(1, REQUEST));
    }

    private static IdempotencyService service(String key, int version, String previous) {
        return new IdempotencyService(null,
                new EnvironmentKeyProvider(new SecurityProperties("unused", key, version, previous)),
                Clock.systemUTC());
    }

    private static String randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
