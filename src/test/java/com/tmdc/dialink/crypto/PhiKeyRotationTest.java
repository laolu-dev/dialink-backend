package com.tmdc.dialink.crypto;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.config.SecurityProperties;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end PHI key rotation (OPEN_QUESTIONS #4) against PostgreSQL. The job runs as the
 * restricted app role, so this also proves the V13 SYSTEM policies let it past RLS.
 * The container is shared by every test class, so each test rotates back to the context's
 * key before it ends.
 */
class PhiKeyRotationTest extends IntegrationTestBase {

    private static final Instant LAST_EDIT = Instant.parse("2026-01-05T10:00:00Z");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PhiCipher cipher;

    @Autowired
    KeyProvider keys;

    @Autowired
    UserAccounts accounts;

    @Autowired
    PhiReencryption contextJob;

    private final DriverManagerDataSource appRole =
            new DriverManagerDataSource(POSTGRES.getJdbcUrl(), APP_ROLE, APP_ROLE_PASSWORD);

    private final String newKey = randomKey();
    private String originalKey;

    /** Plaintext of every value seeded here, by "table.column". */
    private final Map<String, String> plaintexts = new LinkedHashMap<>();
    private UUID profileId;
    private UUID appointmentId;
    private UUID patientId;

    @BeforeEach
    void seed() {
        originalKey = Base64.getEncoder().encodeToString(keys.key(keys.currentVersion()).getEncoded());
        plaintexts.put("patient_profiles.date_of_birth", "1990-04-17");
        plaintexts.put("patient_profiles.address_encrypted", "12 Admiralty Way, Lekki");
        plaintexts.put("patient_profiles.emergency_contact", "{\"name\":\"Ada\",\"phone\":\"+2348000000000\"}");
        plaintexts.put("appointments.reason", "Recurring headaches");
        plaintexts.put("mfa_credentials.secret", "JBSWY3DPEHPK3PXP");

        patientId = account(Role.PATIENT);
        UUID providerUser = account(Role.PROVIDER);
        UUID providerId = Ids.newId();
        profileId = Ids.newId();
        appointmentId = Ids.newId();
        Timestamp lastEdit = Timestamp.from(LAST_EDIT);

        jdbc.update("INSERT INTO provider_profiles (id, user_id, specialty, license_number) VALUES (?, ?, 'GP', ?)",
                providerId, providerUser, "LIC-" + UUID.randomUUID());
        jdbc.update("""
                INSERT INTO patient_profiles (id, user_id, date_of_birth, address_encrypted, emergency_contact, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
                profileId, patientId, encrypted("patient_profiles.date_of_birth"),
                encrypted("patient_profiles.address_encrypted"), encrypted("patient_profiles.emergency_contact"), lastEdit);
        Instant start = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        jdbc.update("""
                INSERT INTO appointments (id, patient_id, provider_id, start_time, end_time, reason, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
                appointmentId, patientId, providerId, Timestamp.from(start), Timestamp.from(start.plus(30, ChronoUnit.MINUTES)),
                encrypted("appointments.reason"), lastEdit);
        jdbc.update("INSERT INTO mfa_credentials (user_id, secret) VALUES (?, ?)",
                patientId, encrypted("mfa_credentials.secret"));
    }

    @AfterEach
    void rotateBackToTheContextKey() {
        EnvironmentKeyProvider back = keys(originalKey, keys.currentVersion(), "2:" + newKey);
        PhiReencryption.Result result = jobAsAppRole(back).run().orElseThrow();

        assertThat(result.remaining()).isZero();
        storedValues().forEach((column, value) -> {
            assertThat(PhiCipher.versionOf(value)).as(column).isEqualTo(keys.currentVersion());
            assertThat(text(cipher.decrypt(value))).as(column).isEqualTo(plaintexts.get(column));
        });
    }

    @Test
    void rotationMovesEveryValueToTheNewKeyWithoutLookingLikeAnEdit() {
        EnvironmentKeyProvider rotated = keys(newKey, 2, "1:" + originalKey);
        PhiCipher rotatedCipher = new PhiCipher(rotated);

        PhiReencryption.Result result = jobAsAppRole(rotated).run().orElseThrow();

        assertThat(result.reencrypted()).isGreaterThanOrEqualTo(plaintexts.size());
        assertThat(result.remaining()).isZero();
        assertThat(result.failed()).isZero();
        storedValues().forEach((column, value) -> {
            assertThat(PhiCipher.versionOf(value)).as(column).isEqualTo(2);
            assertThat(text(rotatedCipher.decrypt(value))).as(column).isEqualTo(plaintexts.get(column));
        });
        assertThat(updatedAt("patient_profiles", profileId)).isEqualTo(LAST_EDIT);
        assertThat(updatedAt("appointments", appointmentId)).isEqualTo(LAST_EDIT);
    }

    @Test
    void aSecondRunFindsNothingLeft() {
        EnvironmentKeyProvider rotated = keys(newKey, 2, "1:" + originalKey);
        jobAsAppRole(rotated).run();

        PhiReencryption.Result again = jobAsAppRole(rotated).run().orElseThrow();

        assertThat(again.reencrypted()).isZero();
        assertThat(again.remaining()).isZero();
    }

    @Test
    void aValueTheJobCannotDecryptIsCountedAndSkipped() {
        byte[] damaged = jdbc.queryForObject("SELECT reason FROM appointments WHERE id = ?", byte[].class, appointmentId);
        damaged[damaged.length - 1] ^= 1;
        jdbc.update("UPDATE appointments SET reason = ? WHERE id = ?", damaged, appointmentId);
        plaintexts.remove("appointments.reason");

        PhiReencryption.Result result = jobAsAppRole(keys(newKey, 2, "1:" + originalKey)).run().orElseThrow();

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.remaining()).isEqualTo(1);
        // Clean up so the shared container holds no value that cannot be read.
        jdbc.update("UPDATE appointments SET reason = NULL WHERE id = ?", appointmentId);
    }

    @Test
    void withoutARetiredKeyTheJobDoesNothing() {
        assertThat(contextJob.run()).isEmpty();
    }

    @Test
    void ordinaryWritesStillMoveUpdatedAt() {
        jdbc.update("UPDATE appointments SET status = 'CONFIRMED' WHERE id = ?", appointmentId);

        assertThat(updatedAt("appointments", appointmentId)).isAfter(LAST_EDIT);
    }

    private PhiReencryption jobAsAppRole(KeyProvider provider) {
        return new PhiReencryption(new JdbcTemplate(appRole), new DataSourceTransactionManager(appRole),
                new PhiCipher(provider), provider);
    }

    private Map<String, byte[]> storedValues() {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (String column : plaintexts.keySet()) {
            String[] parts = column.split("\\.");
            String idColumn = parts[0].equals("mfa_credentials") ? "user_id" : "id";
            UUID id = switch (parts[0]) {
                case "patient_profiles" -> profileId;
                case "appointments" -> appointmentId;
                default -> patientId;
            };
            values.put(column, jdbc.queryForObject(
                    "SELECT " + parts[1] + " FROM " + parts[0] + " WHERE " + idColumn + " = ?", byte[].class, id));
        }
        return values;
    }

    private Instant updatedAt(String table, UUID id) {
        return jdbc.queryForObject("SELECT updated_at FROM " + table + " WHERE id = ?", Timestamp.class, id).toInstant();
    }

    private byte[] encrypted(String column) {
        return cipher.encrypt(plaintexts.get(column).getBytes(StandardCharsets.UTF_8));
    }

    private UUID account(Role role) {
        return accounts.create(new NewAccount("rotation-" + UUID.randomUUID() + "@example.com", "Test", "User", null, role),
                "rotation test password").getId();
    }

    private static EnvironmentKeyProvider keys(String currentKey, int version, String previous) {
        return new EnvironmentKeyProvider(new SecurityProperties("unused", currentKey, version, previous));
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
