package com.tmdc.dialink.security;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Row-level security on appointments, and treating providers' read access to patient
 * profiles (V8). Exercised as the restricted app role; the test's own connection is the
 * schema owner, which bypasses RLS, and sets up the rows.
 */
class AppointmentRowSecurityTest extends IntegrationTestBase {

    private static final Instant START = Instant.now().plus(10, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserAccounts accounts;

    private User patientA;
    private User patientB;
    private User providerUser;
    private UUID providerId;
    private User otherProviderUser;
    private UUID appointmentA;

    @BeforeEach
    void rows() {
        patientA = account(Role.PATIENT);
        patientB = account(Role.PATIENT);
        providerUser = account(Role.PROVIDER);
        providerId = profileFor(providerUser);
        otherProviderUser = account(Role.PROVIDER);
        profileFor(otherProviderUser);
        appointmentA = insertAppointment(patientA, START);
        insertAppointment(patientB, START.plus(1, ChronoUnit.HOURS));
        jdbc.update("INSERT INTO patient_profiles (id, user_id, gender) VALUES (?, ?, 'x')", Ids.newId(), patientA.getId());
    }

    @Test
    void aPatientSeesOnlyTheirOwnAppointments() throws SQLException {
        try (Connection app = as(patientA, "PATIENT")) {
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE provider_id = ?", providerId)).isOne();
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE id = ?", appointmentA)).isOne();
        }
    }

    @Test
    void aProviderSeesTheAppointmentsWithThemOnly() throws SQLException {
        try (Connection app = as(providerUser, "PROVIDER")) {
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE provider_id = ?", providerId)).isEqualTo(2);
        }
        try (Connection app = as(otherProviderUser, "PROVIDER")) {
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE provider_id = ?", providerId)).isZero();
        }
    }

    @Test
    void adminsSeeEverythingAndMissingContextSeesNothing() throws SQLException {
        try (Connection app = as(account(Role.ADMIN), "ADMIN")) {
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE provider_id = ?", providerId)).isEqualTo(2);
        }
        try (Connection app = DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP_ROLE, APP_ROLE_PASSWORD)) {
            assertThat(count(app, "SELECT count(*) FROM appointments WHERE provider_id = ?", providerId)).isZero();
        }
    }

    @Test
    void nobodyChangesAnAppointmentTheyAreNotPartOf() throws SQLException {
        try (Connection app = as(patientB, "PATIENT");
             PreparedStatement update = app.prepareStatement("UPDATE appointments SET status = 'CANCELLED' WHERE id = ?")) {
            update.setObject(1, appointmentA);
            assertThat(update.executeUpdate()).isZero();
        }
        try (Connection app = as(otherProviderUser, "PROVIDER");
             PreparedStatement update = app.prepareStatement("UPDATE appointments SET status = 'CONFIRMED' WHERE id = ?")) {
            update.setObject(1, appointmentA);
            assertThat(update.executeUpdate()).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, appointmentA))
                .isEqualTo("REQUESTED");
    }

    @Test
    void onlyThePatientThemselvesOrAnAdminInserts() throws SQLException {
        try (Connection app = as(patientB, "PATIENT")) {
            assertThatThrownBy(() -> insert(app, patientA, START.plus(2, ChronoUnit.HOURS)))
                    .hasMessageContaining("row-level security");
        }
        try (Connection app = as(providerUser, "PROVIDER")) {
            assertThatThrownBy(() -> insert(app, patientA, START.plus(2, ChronoUnit.HOURS)))
                    .hasMessageContaining("row-level security");
        }
        try (Connection app = as(patientB, "PATIENT")) {
            insert(app, patientB, START.plus(2, ChronoUnit.HOURS));
        }
    }

    @Test
    void theDoubleBookingConstraintSeesRowsTheCallerCannot() throws SQLException {
        try (Connection app = as(patientB, "PATIENT")) {
            assertThatThrownBy(() -> insert(app, patientB, START))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23P01"));
        }
    }

    @Test
    void aTreatingProviderReadsThePatientsProfileUntilTheAppointmentIsCancelled() throws SQLException {
        String profileOfA = "SELECT count(*) FROM patient_profiles WHERE user_id = ?";
        try (Connection app = as(providerUser, "PROVIDER")) {
            assertThat(count(app, profileOfA, patientA.getId())).isOne();
            try (PreparedStatement update = app.prepareStatement("UPDATE patient_profiles SET gender = 'y' WHERE user_id = ?")) {
                update.setObject(1, patientA.getId());
                assertThat(update.executeUpdate()).as("read-only").isZero();
            }
        }
        try (Connection app = as(otherProviderUser, "PROVIDER")) {
            assertThat(count(app, profileOfA, patientA.getId())).isZero();
        }
        // The provider policy grants nothing to other roles.
        try (Connection app = as(patientB, "PATIENT")) {
            assertThat(count(app, profileOfA, patientA.getId())).isZero();
        }

        jdbc.update("UPDATE appointments SET status = 'CANCELLED' WHERE id = ?", appointmentA);
        try (Connection app = as(providerUser, "PROVIDER")) {
            assertThat(count(app, profileOfA, patientA.getId())).isZero();
        }
    }

    @Test
    void busyTimesAreVisibleToEveryoneButOnlyAsTimes() throws SQLException {
        try (Connection app = as(patientB, "PATIENT");
             PreparedStatement query = app.prepareStatement("SELECT * FROM provider_busy_ranges(?, ?, ?)")) {
            query.setObject(1, providerId);
            query.setTimestamp(2, Timestamp.from(START.minus(1, ChronoUnit.DAYS)));
            query.setTimestamp(3, Timestamp.from(START.plus(1, ChronoUnit.DAYS)));
            try (ResultSet rs = query.executeQuery()) {
                assertThat(rs.getMetaData().getColumnCount()).as("start and end only").isEqualTo(2);
                int rows = 0;
                while (rs.next()) {
                    rows++;
                }
                assertThat(rows).as("patient A's appointment included, though RLS hides the row").isEqualTo(2);
            }
        }
    }

    @Test
    void busyTimesCannotBeDumpedInOneCall() throws SQLException {
        try (Connection app = as(patientB, "PATIENT");
             PreparedStatement query = app.prepareStatement("SELECT * FROM provider_busy_ranges(?, ?, ?)")) {
            query.setObject(1, providerId);
            query.setTimestamp(2, Timestamp.from(START.minus(1, ChronoUnit.DAYS)));
            query.setTimestamp(3, Timestamp.from(START.plus(40, ChronoUnit.DAYS)));
            assertThatThrownBy(query::executeQuery).hasMessageContaining("at most 32 days");
        }
    }

    // --- helpers -------------------------------------------------------------------------

    private User account(Role role) {
        return accounts.create(new NewAccount("rls-appt-" + UUID.randomUUID() + "@example.com", "Test", "User", null, role),
                "rls test password");
    }

    private UUID profileFor(User user) {
        UUID id = Ids.newId();
        jdbc.update("INSERT INTO provider_profiles (id, user_id, specialty, license_number) VALUES (?, ?, 'GP', ?)",
                id, user.getId(), "LIC-" + id);
        return id;
    }

    private UUID insertAppointment(User patient, Instant start) {
        UUID id = Ids.newId();
        jdbc.update("INSERT INTO appointments (id, patient_id, provider_id, start_time, end_time) VALUES (?, ?, ?, ?, ?)",
                id, patient.getId(), providerId, Timestamp.from(start), Timestamp.from(start.plus(30, ChronoUnit.MINUTES)));
        return id;
    }

    private void insert(Connection app, User patient, Instant start) throws SQLException {
        try (PreparedStatement insert = app.prepareStatement(
                "INSERT INTO appointments (id, patient_id, provider_id, start_time, end_time) VALUES (?, ?, ?, ?, ?)")) {
            insert.setObject(1, Ids.newId());
            insert.setObject(2, patient.getId());
            insert.setObject(3, providerId);
            insert.setTimestamp(4, Timestamp.from(start));
            insert.setTimestamp(5, Timestamp.from(start.plus(30, ChronoUnit.MINUTES)));
            insert.executeUpdate();
        }
    }

    /** A connection as the app role inside a transaction carrying the given caller, as the transaction manager sets it. */
    private static Connection as(User user, String role) throws SQLException {
        Connection app = DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP_ROLE, APP_ROLE_PASSWORD);
        app.setAutoCommit(false);
        try (PreparedStatement statement = app.prepareStatement(RowSecurityTransactionManager.SET_CONTEXT)) {
            statement.setString(1, user.getId().toString());
            statement.setString(2, role);
            statement.execute();
        }
        return app;
    }

    private static int count(Connection app, String sql, UUID parameter) throws SQLException {
        try (PreparedStatement query = app.prepareStatement(sql)) {
            query.setObject(1, parameter);
            try (ResultSet rs = query.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
