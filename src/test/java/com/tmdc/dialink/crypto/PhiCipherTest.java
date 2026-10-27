package com.tmdc.dialink.crypto;

import com.tmdc.dialink.config.SecurityProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhiCipherTest {

    private final PhiCipher cipher = new PhiCipher(provider(randomKey(32)));

    @Test
    void roundTripsAndLaysOutVersionNonceCiphertextTag() {
        byte[] plaintext = "12 Admiralty Way, Lekki".getBytes(StandardCharsets.UTF_8);

        byte[] stored = cipher.encrypt(plaintext);

        assertThat(stored[0]).isEqualTo((byte) EnvironmentKeyProvider.VERSION);
        assertThat(stored).hasSize(1 + 12 + plaintext.length + 16);
        assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain("Admiralty");
        assertThat(cipher.decrypt(stored)).isEqualTo(plaintext);
    }

    @Test
    void sameValueEncryptsDifferentlyEachTime() {
        byte[] plaintext = "1990-04-17".getBytes(StandardCharsets.UTF_8);
        assertThat(cipher.encrypt(plaintext)).isNotEqualTo(cipher.encrypt(plaintext));
    }

    @Test
    void tamperedCiphertextIsRejectedWithoutRevealingData() {
        byte[] stored = cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8));
        stored[stored.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(stored))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("secret");
    }

    @Test
    void anotherKeyCannotDecrypt() {
        byte[] stored = cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8));
        PhiCipher other = new PhiCipher(provider(randomKey(32)));

        assertThatThrownBy(() -> other.decrypt(stored)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unknownKeyVersionIsRejected() {
        byte[] stored = cipher.encrypt("secret".getBytes(StandardCharsets.UTF_8));
        stored[0] = 2;

        assertThatThrownBy(() -> cipher.decrypt(stored)).hasMessageContaining("version 2");
    }

    @Test
    void truncatedValueIsRejected() {
        assertThatThrownBy(() -> cipher.decrypt(new byte[10])).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keyMustBe32BytesOfBase64() {
        assertThatThrownBy(() -> provider(randomKey(16))).hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> provider("not base64!")).hasMessageContaining("base64");
    }

    @Test
    void convertersKeepNullAndRoundTrip() {
        EncryptedLocalDateConverter dates = new EncryptedLocalDateConverter(cipher);
        EncryptedStringConverter strings = new EncryptedStringConverter(cipher);

        assertThat(dates.convertToDatabaseColumn(null)).isNull();
        assertThat(strings.convertToEntityAttribute(null)).isNull();
        LocalDate dob = LocalDate.of(1990, 4, 17);
        assertThat(dates.convertToEntityAttribute(dates.convertToDatabaseColumn(dob))).isEqualTo(dob);
        assertThat(strings.convertToEntityAttribute(strings.convertToDatabaseColumn("Ikeja"))).isEqualTo("Ikeja");
    }

    private static EnvironmentKeyProvider provider(String base64Key) {
        return new EnvironmentKeyProvider(new SecurityProperties("unused", base64Key));
    }

    private static String randomKey(int bytes) {
        byte[] key = new byte[bytes];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
