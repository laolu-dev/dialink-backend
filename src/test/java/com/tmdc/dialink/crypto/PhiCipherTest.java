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

        assertThat(stored[0]).isEqualTo((byte) EnvironmentKeyProvider.DEFAULT_VERSION);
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

    // --- key rotation (OPEN_QUESTIONS #4) ----------------------------------------------

    @Test
    void rotatedCipherReadsOldValuesAndWritesWithTheNewKey() {
        String oldKey = randomKey(32);
        PhiCipher before = new PhiCipher(provider(oldKey));
        byte[] old = before.encrypt("Ikeja".getBytes(StandardCharsets.UTF_8));

        PhiCipher after = new PhiCipher(rotated(randomKey(32), 2, "1:" + oldKey));

        assertThat(after.decrypt(old)).isEqualTo("Ikeja".getBytes(StandardCharsets.UTF_8));
        byte[] moved = after.reencrypt(old);
        assertThat(PhiCipher.versionOf(moved)).isEqualTo(2);
        assertThat(after.decrypt(moved)).isEqualTo("Ikeja".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> before.decrypt(moved)).hasMessageContaining("version 2");
    }

    @Test
    void previousKeysAreListedAndParsedLeniently() {
        KeyProvider keys = rotated(randomKey(32), 3, " 1:" + randomKey(32) + " , 2:" + randomKey(32) + " ");

        assertThat(keys.currentVersion()).isEqualTo(3);
        assertThat(keys.versions()).containsExactly(1, 2, 3);
    }

    @Test
    void misconfiguredRotationFailsWithoutRevealingKeys() {
        String key = randomKey(32);
        assertThatThrownBy(() -> rotated(key, 1, "1:" + randomKey(32)))
                .hasMessageContaining("configured twice").hasMessageNotContaining(key);
        assertThatThrownBy(() -> rotated(key, 2, randomKey(32)))
                .hasMessageContaining("version:base64");
        assertThatThrownBy(() -> rotated(key, 2, "one:" + randomKey(32)))
                .hasMessageContaining("version number");
        assertThatThrownBy(() -> rotated(key, 2, "0:" + randomKey(32)))
                .hasMessageContaining("1 to 255");
        assertThatThrownBy(() -> rotated(key, 2, "1:" + randomKey(16)))
                .hasMessageContaining("version 1").hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> rotated(key, 300, null))
                .hasMessageContaining("1 to 255");
    }

    private static EnvironmentKeyProvider rotated(String currentKey, int version, String previous) {
        return new EnvironmentKeyProvider(new SecurityProperties("unused", currentKey, version, previous));
    }

    private static EnvironmentKeyProvider provider(String base64Key) {
        return new EnvironmentKeyProvider(new SecurityProperties("unused", base64Key, null, null));
    }

    private static String randomKey(int bytes) {
        byte[] key = new byte[bytes];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
