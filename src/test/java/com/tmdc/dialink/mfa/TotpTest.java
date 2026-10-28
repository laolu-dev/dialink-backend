package com.tmdc.dialink.mfa;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TotpTest {

    /** RFC 6238 appendix B test secret (SHA-1): ASCII "12345678901234567890". */
    private static final String RFC_SECRET = Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void matchesTheRfc6238TestVectors() {
        // The RFC lists 8-digit values; authenticator apps use the last 6.
        assertThat(Totp.code(RFC_SECRET, Instant.ofEpochSecond(59))).isEqualTo("287082");
        assertThat(Totp.code(RFC_SECRET, Instant.ofEpochSecond(1111111109))).isEqualTo("081804");
        assertThat(Totp.code(RFC_SECRET, Instant.ofEpochSecond(1234567890))).isEqualTo("005924");
        assertThat(Totp.code(RFC_SECRET, Instant.ofEpochSecond(2000000000))).isEqualTo("279037");
    }

    @Test
    void base32RoundTripsAndSecretsAre160Bits() {
        String secret = Totp.newSecret();
        assertThat(secret).matches("[A-Z2-7]{32}");
        assertThat(Totp.unbase32(secret)).hasSize(20);
        assertThat(Totp.base32(Totp.unbase32(secret))).isEqualTo(secret);
        assertThat(Totp.newSecret()).isNotEqualTo(secret);
    }

    @Test
    void acceptsOneStepOfDriftEitherSideAndNothingFurther() {
        Instant now = Instant.ofEpochSecond(1_800_000_000L);
        String secret = Totp.newSecret();
        long step = Totp.step(now);
        for (int drift : new int[]{-1, 0, 1}) {
            String code = Totp.code(secret, now.plusSeconds(30L * drift));
            assertThat(Totp.verify(secret, code, now, null)).hasValue(step + drift);
        }
        assertThat(Totp.verify(secret, Totp.code(secret, now.plusSeconds(90)), now, null)).isEmpty();
        assertThat(Totp.verify(secret, Totp.code(secret, now.minusSeconds(90)), now, null)).isEmpty();
    }

    @Test
    void aCodeCannotBeReplayedOnceItsStepIsUsed() {
        Instant now = Instant.ofEpochSecond(1_800_000_000L);
        String secret = Totp.newSecret();
        String code = Totp.code(secret, now);
        long used = Totp.verify(secret, code, now, null).orElseThrow();
        assertThat(Totp.verify(secret, code, now, used)).isEmpty();
        assertThat(Totp.verify(secret, Totp.code(secret, now.plusSeconds(30)), now, used)).hasValue(used + 1);
    }

    @Test
    void malformedCodesAreRejected() {
        String secret = Totp.newSecret();
        Instant now = Instant.now();
        for (String bad : new String[]{null, "", "12345", "1234567", "12a456", " 123456"}) {
            assertThat(Totp.verify(secret, bad, now, null)).as(String.valueOf(bad)).isEmpty();
        }
    }
}
