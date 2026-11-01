package com.tmdc.dialink.db;

import com.tmdc.dialink.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies the Flyway schema against PostgreSQL 18: structure via the system catalog,
 * and the guarantees that matter (no double-booking, append-only audit, least privilege)
 * by exercising them directly.
 */
class SchemaMigrationTest extends IntegrationTestBase {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String RAISED_EXCEPTION = "P0001";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Flyway flyway;

    @Nested
    class Structure {

        @Test
        void allMigrationsApplied() {
            assertThat(Arrays.stream(flyway.info().applied()).map(MigrationInfo::getScript))
                    .containsExactly(
                            "V1__core_schema.sql",
                            "V2__appointments_constraints.sql",
                            "V3__app_role_grants.sql",
                            "V4__provider_time_zone.sql",
                            "V5__patient_profiles_rls.sql",
                            "V6__user_names.sql",
                            "V7__account_invites.sql",
                            "V8__appointments_rls.sql",
                            "V9__booking_limits_reschedule.sql",
                            "V10__rate_limits.sql",
                            "V11__mfa.sql",
                            "V12__token_version.sql",
                            "V13__phi_key_rotation.sql",
                            "V14__email_and_account_tokens.sql",
                            "V15__appointment_reminders.sql",
                            "V16__account_status_audit.sql",
                            "V17__google_sign_in.sql",
                            "V18__unlink_google.sql");
            assertThat(flyway.info().pending()).isEmpty();
        }

        @Test
        void allTablesExist() {
            List<String> tables = jdbc.queryForList(
                    "SELECT table_name FROM information_schema.tables "
                            + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE' "
                            + "AND table_name <> 'flyway_schema_history'",
                    String.class);
            assertThat(tables).containsExactlyInAnyOrder(
                    "users", "patient_profiles", "provider_profiles", "provider_schedules",
                    "appointments", "appointment_audit_log", "refresh_tokens", "idempotency_keys",
                    "account_invites", "rate_limit_counters", "mfa_credentials", "mfa_recovery_codes", "mfa_challenges",
                    "account_tokens", "email_outbox", "account_status_audit_log", "user_identities");
        }

        @Test
        void primaryKeysAreUuid() {
            List<String> nonUuidIds = jdbc.queryForList(
                    "SELECT table_name FROM information_schema.columns "
                            + "WHERE table_schema = 'public' AND column_name = 'id' AND data_type <> 'uuid'",
                    String.class);
            assertThat(nonUuidIds).isEmpty();
        }

        @Test
        void foreignKeysExist() {
            Set<String> fks = jdbc.queryForList("""
                            SELECT c.conrelid::regclass || '.' || a.attname || ' -> ' || c.confrelid::regclass AS fk
                            FROM pg_constraint c
                            JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                            WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                            """, String.class)
                    .stream().collect(Collectors.toSet());
            assertThat(fks).containsExactlyInAnyOrder(
                    "patient_profiles.user_id -> users",
                    "provider_profiles.user_id -> users",
                    "provider_schedules.provider_id -> provider_profiles",
                    "appointments.patient_id -> users",
                    "appointments.provider_id -> provider_profiles",
                    "appointment_audit_log.appointment_id -> appointments",
                    "appointment_audit_log.changed_by -> users",
                    "appointments.rescheduled_from -> appointments",
                    "refresh_tokens.user_id -> users",
                    "refresh_tokens.replaced_by -> refresh_tokens",
                    "idempotency_keys.user_id -> users",
                    "account_invites.user_id -> users",
                    "account_invites.created_by -> users",
                    "mfa_credentials.user_id -> users",
                    "mfa_recovery_codes.user_id -> users",
                    "mfa_challenges.user_id -> users",
                    "account_tokens.user_id -> users",
                    "account_status_audit_log.user_id -> users",
                    "account_status_audit_log.changed_by -> users",
                    "user_identities.user_id -> users");
        }

        @Test
        void everyForeignKeyIsIndexed() {
            // An FK is covered when its columns are the leading columns of some index.
            List<String> unindexed = jdbc.queryForList("""
                    SELECT c.conrelid::regclass || '.' || c.conname
                    FROM pg_constraint c
                    WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace
                      AND NOT EXISTS (
                        SELECT 1 FROM pg_index i
                        WHERE i.indrelid = c.conrelid
                          AND (i.indkey::int2[])[0:cardinality(c.conkey) - 1] @> c.conkey
                          AND (i.indkey::int2[])[0:cardinality(c.conkey) - 1] <@ c.conkey)
                    """, String.class);
            assertThat(unindexed).isEmpty();
        }

        @Test
        void uniqueConstraintsExist() {
            Set<String> uniques = jdbc.queryForList("""
                            SELECT c.conrelid::regclass || '(' || string_agg(a.attname, ',' ORDER BY a.attname) || ')'
                            FROM pg_constraint c
                            JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                            WHERE c.contype IN ('u', 'p') AND c.connamespace = 'public'::regnamespace
                            GROUP BY c.oid, c.conrelid
                            """, String.class)
                    .stream().collect(Collectors.toSet());
            assertThat(uniques).contains(
                    "patient_profiles(user_id)",
                    "provider_profiles(user_id)",
                    "provider_profiles(license_number)",
                    "provider_profiles(npi_number)",
                    "refresh_tokens(token_hash)",
                    "idempotency_keys(key,user_id)",
                    "account_invites(token_hash)");

            String emailIndex = jdbc.queryForObject(
                    "SELECT indexdef FROM pg_indexes WHERE indexname = 'ux_users_email'", String.class);
            assertThat(emailIndex)
                    .contains("UNIQUE")
                    .contains("lower((email)::text)")
                    .contains("WHERE (deleted_at IS NULL)");
        }

        @Test
        void exclusionConstraintExists() {
            String def = jdbc.queryForObject("""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                    WHERE conname = 'no_provider_overlap' AND contype = 'x'
                      AND conrelid = 'appointments'::regclass
                    """, String.class);
            assertThat(def)
                    .contains("USING gist")
                    .contains("provider_id WITH =")
                    .contains("tstzrange(start_time, end_time) WITH &&")
                    .contains("deleted_at IS NULL");
        }

        @Test
        void auditTriggersExist() {
            List<String> triggers = jdbc.queryForList(
                    "SELECT tgname FROM pg_trigger WHERE tgrelid = 'appointment_audit_log'::regclass AND NOT tgisinternal",
                    String.class);
            assertThat(triggers).containsExactlyInAnyOrder("trg_audit_no_update_delete", "trg_audit_no_truncate");
        }

        @Test
        void timestampsAreTimestamptz() {
            List<String> wrong = jdbc.queryForList("""
                    SELECT table_name || '.' || column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
                      AND data_type IN ('timestamp without time zone', 'date')
                    """, String.class);
            assertThat(wrong).isEmpty();
        }
    }

    @Nested
    class Constraints {

        @Test
        void onlyInvitedAccountsMayLackAPassword() {
            String sql = "INSERT INTO users (id, email, password_hash, role, status) VALUES (?, ?, NULL, 'PROVIDER', ?)";
            jdbc.update(sql, UUID.randomUUID(), "inv-" + UUID.randomUUID() + "@example.com", "INVITED");

            assertSqlState(() -> jdbc.update(sql, UUID.randomUUID(), "act-" + UUID.randomUUID() + "@example.com", "ACTIVE"),
                    CHECK_VIOLATION);
        }

        @Test
        void emailIsUniqueCaseInsensitively() {
            String email = "dup-" + UUID.randomUUID() + "@example.com";
            insertUser(email, "PATIENT");

            assertSqlState(() -> insertUser(email.toUpperCase(), "PATIENT"), UNIQUE_VIOLATION);
        }

        @Test
        void softDeletedEmailCanBeReused() {
            String email = "reuse-" + UUID.randomUUID() + "@example.com";
            UUID first = insertUser(email, "PATIENT");
            jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", first);

            insertUser(email, "PATIENT");
        }

        @Test
        void unknownRoleIsRejected() {
            assertSqlState(() -> insertUser("role-" + UUID.randomUUID() + "@example.com", "ROOT"), CHECK_VIOLATION);
        }

        @Test
        void appointmentMustEndAfterItStarts() {
            UUID patient = insertUser("p-" + UUID.randomUUID() + "@example.com", "PATIENT");
            UUID provider = insertProvider();
            Instant start = futureSlot();

            assertSqlState(() -> insertAppointment(patient, provider, start, start, "REQUESTED"), CHECK_VIOLATION);
        }

        @Test
        void updatedAtIsMaintainedByTrigger() {
            UUID user = insertUser("ts-" + UUID.randomUUID() + "@example.com", "PATIENT");
            jdbc.update("UPDATE users SET updated_at = '2000-01-01T00:00:00Z' WHERE id = ?", user);

            Instant updatedAt = jdbc.queryForObject("SELECT updated_at FROM users WHERE id = ?", Instant.class, user);
            assertThat(updatedAt).isAfter(Instant.now().minus(1, ChronoUnit.MINUTES));
        }
    }

    @Nested
    class DoubleBooking {

        @Test
        void overlappingActiveAppointmentsAreRejected() {
            UUID patient = insertUser("o-" + UUID.randomUUID() + "@example.com", "PATIENT");
            UUID provider = insertProvider();
            Instant start = futureSlot();
            insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");

            assertSqlState(() -> insertAppointment(patient, provider,
                    start.plus(15, ChronoUnit.MINUTES), start.plus(45, ChronoUnit.MINUTES), "CONFIRMED"),
                    EXCLUSION_VIOLATION);
        }

        @Test
        void backToBackSlotsAreAllowed() {
            UUID patient = insertUser("b-" + UUID.randomUUID() + "@example.com", "PATIENT");
            UUID provider = insertProvider();
            Instant start = futureSlot();
            insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "CONFIRMED");

            insertAppointment(patient, provider,
                    start.plus(30, ChronoUnit.MINUTES), start.plus(60, ChronoUnit.MINUTES), "REQUESTED");
        }

        @Test
        void cancelledAppointmentDoesNotBlockTheSlot() {
            UUID patient = insertUser("c-" + UUID.randomUUID() + "@example.com", "PATIENT");
            UUID provider = insertProvider();
            Instant start = futureSlot();
            insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "CANCELLED");

            insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
        }

        @Test
        void softDeletedAppointmentDoesNotBlockTheSlot() {
            UUID patient = insertUser("d-" + UUID.randomUUID() + "@example.com", "PATIENT");
            UUID provider = insertProvider();
            Instant start = futureSlot();
            UUID first = insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
            jdbc.update("UPDATE appointments SET deleted_at = now() WHERE id = ?", first);

            insertAppointment(patient, provider, start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
        }

        @Test
        void differentProvidersMayShareASlot() {
            Instant start = futureSlot();
            insertAppointment(insertUser("s-" + UUID.randomUUID() + "@example.com", "PATIENT"), insertProvider(),
                    start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");

            insertAppointment(insertUser("s-" + UUID.randomUUID() + "@example.com", "PATIENT"), insertProvider(),
                    start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
        }

        @Test
        void aPatientCannotHoldOverlappingAppointmentsEvenWithDifferentProviders() {
            UUID patient = insertUser("s-" + UUID.randomUUID() + "@example.com", "PATIENT");
            Instant start = futureSlot();
            UUID first = insertAppointment(patient, insertProvider(), start, start.plus(30, ChronoUnit.MINUTES), "CONFIRMED");

            assertSqlState(() -> insertAppointment(patient, insertProvider(),
                    start.plus(15, ChronoUnit.MINUTES), start.plus(45, ChronoUnit.MINUTES), "REQUESTED"), EXCLUSION_VIOLATION);
            insertAppointment(patient, insertProvider(), start.plus(30, ChronoUnit.MINUTES), start.plus(60, ChronoUnit.MINUTES), "REQUESTED");
            jdbc.update("UPDATE appointments SET status = 'CANCELLED' WHERE id = ?", first);
            insertAppointment(patient, insertProvider(), start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
        }
    }

    @Nested
    class AuditLog {

        @Test
        void rejectsUpdateEvenForTheOwner() {
            UUID audit = insertAuditRow(jdbc);

            assertSqlState(() -> jdbc.update(
                    "UPDATE appointment_audit_log SET new_status = 'CANCELLED' WHERE id = ?", audit), RAISED_EXCEPTION);
        }

        @Test
        void rejectsDeleteEvenForTheOwner() {
            UUID audit = insertAuditRow(jdbc);

            assertSqlState(() -> jdbc.update("DELETE FROM appointment_audit_log WHERE id = ?", audit), RAISED_EXCEPTION);
        }

        @Test
        void rejectsTruncate() {
            insertAuditRow(jdbc);

            assertSqlState(() -> jdbc.execute("TRUNCATE appointment_audit_log CASCADE"), RAISED_EXCEPTION);
        }
    }

    @Nested
    class AppRolePrivileges {

        @Test
        void appRoleIsNotSuperuserNorOwner() {
            Map<String, Object> role = jdbc.queryForMap(
                    "SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = ?", APP_ROLE);
            assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false);

            String owner = jdbc.queryForObject(
                    "SELECT tableowner FROM pg_tables WHERE tablename = 'appointment_audit_log'", String.class);
            assertThat(owner).isNotEqualTo(APP_ROLE);
        }

        @Test
        void appRoleCanInsertAndSelectAudit() {
            withAppRole(app -> {
                // The appointment is set up as the owner: as the app role, RLS (V8) needs a caller.
                UUID audit = insertAuditRow(jdbc, app);
                assertThat(app.queryForObject(
                        "SELECT count(*) FROM appointment_audit_log WHERE id = ?", Integer.class, audit)).isEqualTo(1);
            });
        }

        @Test
        void appRoleHasNoUpdateOrDeleteOnAudit() {
            Set<String> privileges = tablePrivileges("appointment_audit_log");
            assertThat(privileges).containsExactlyInAnyOrder("SELECT", "INSERT");

            withAppRole(app -> assertSqlState(() -> app.update(
                    "UPDATE appointment_audit_log SET new_status = 'CANCELLED'"), INSUFFICIENT_PRIVILEGE));
        }

        @Test
        void appRoleCannotHardDeleteUsersOrAppointments() {
            assertThat(tablePrivileges("users")).doesNotContain("DELETE", "TRUNCATE");
            assertThat(tablePrivileges("appointments")).doesNotContain("DELETE", "TRUNCATE");

            withAppRole(app -> {
                assertSqlState(() -> app.update("DELETE FROM users WHERE false"), INSUFFICIENT_PRIVILEGE);
                assertSqlState(() -> app.update("DELETE FROM appointments WHERE false"), INSUFFICIENT_PRIVILEGE);
            });
        }

        @Test
        void invitesAreKeptAsARecordOfWhoInvitedWhom() {
            assertThat(tablePrivileges("account_invites")).containsExactlyInAnyOrder("SELECT", "INSERT", "UPDATE");
        }

        private Set<String> tablePrivileges(String table) {
            return jdbc.queryForList(
                            "SELECT privilege_type FROM information_schema.role_table_grants "
                                    + "WHERE grantee = ? AND table_name = ?",
                            String.class, APP_ROLE, table)
                    .stream().collect(Collectors.toSet());
        }

        private void withAppRole(java.util.function.Consumer<JdbcTemplate> action) {
            SingleConnectionDataSource ds = new SingleConnectionDataSource(
                    POSTGRES.getJdbcUrl(), APP_ROLE, APP_ROLE_PASSWORD, true);
            try {
                action.accept(new JdbcTemplate(ds));
            } finally {
                ds.destroy();
            }
        }
    }

    // --- fixtures -------------------------------------------------------------------------

    private UUID insertUser(String email, String role) {
        return insertUser(jdbc, email, role);
    }

    private static UUID insertUser(JdbcTemplate db, String email, String role) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'not-a-real-hash', ?)",
                id, email, role);
        return id;
    }

    private UUID insertProvider() {
        return insertProvider(jdbc);
    }

    private static UUID insertProvider(JdbcTemplate db) {
        UUID user = insertUser(db, "dr-" + UUID.randomUUID() + "@example.com", "PROVIDER");
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO provider_profiles (id, user_id, specialty, license_number) VALUES (?, ?, 'GP', ?)",
                id, user, "LIC-" + id);
        return id;
    }

    private UUID insertAppointment(UUID patient, UUID provider, Instant start, Instant end, String status) {
        return insertAppointment(jdbc, patient, provider, start, end, status);
    }

    private static UUID insertAppointment(JdbcTemplate db, UUID patient, UUID provider,
                                          Instant start, Instant end, String status) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO appointments (id, patient_id, provider_id, start_time, end_time, status) "
                        + "VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz, ?)",
                id, patient, provider, start.toString(), end.toString(), status);
        return id;
    }

    private static UUID insertAuditRow(JdbcTemplate db) {
        return insertAuditRow(db, db);
    }

    private static UUID insertAuditRow(JdbcTemplate setup, JdbcTemplate db) {
        UUID patient = insertUser(setup, "a-" + UUID.randomUUID() + "@example.com", "PATIENT");
        Instant start = futureSlot();
        UUID appointment = insertAppointment(setup, patient, insertProvider(setup),
                start, start.plus(30, ChronoUnit.MINUTES), "REQUESTED");
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO appointment_audit_log (id, appointment_id, old_status, new_status, changed_by, request_id, ip_address) "
                        + "VALUES (?, ?, NULL, 'REQUESTED', ?, 'test', '127.0.0.1'::inet)",
                id, appointment, patient);
        return id;
    }

    private static Instant futureSlot() {
        return Instant.now().plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
    }

    private static void assertSqlState(Runnable action, String expectedState) {
        assertThatThrownBy(action::run)
                .satisfies(e -> assertThat(sqlState(e)).as("SQLState").isEqualTo(expectedState));
    }

    private static String sqlState(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
