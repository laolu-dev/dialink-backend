package com.tmdc.dialink.security;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Row-level security on patient_profiles (V5). Tests run as the schema owner, which bypasses
 * RLS, so the policy is exercised over a separate connection as the restricted app role.
 */
class RowSecurityTest extends IntegrationTestBase {

    private static final String SETTINGS =
            "select current_setting('dialink.user_id', true) || '|' || current_setting('dialink.role', true)";

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    AccessTokenService accessTokens;

    @Autowired
    JwtDecoder jwtDecoder;

    private User patientA;
    private User patientB;

    @BeforeEach
    void profiles() {
        patientA = patient();
        patientB = patient();
        for (User p : new User[]{patientA, patientB}) {
            jdbc.update("INSERT INTO patient_profiles (id, user_id, gender) VALUES (?, ?, 'x')", Ids.newId(), p.getId());
        }
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // --- the transaction manager sets the caller context ---------------------------------

    @Test
    void everyTransactionCarriesTheCallerFromTheAccessToken() {
        authenticateAs(patientA);
        assertThat(settingsInNewTransaction())
                .isEqualTo(patientA.getId() + "|PATIENT");
    }

    @Test
    void withoutAnAccessTokenTheContextIsEmpty() {
        assertThat(settingsInNewTransaction()).isEqualTo("|");
    }

    @Test
    void contextDoesNotOutliveItsTransaction() {
        authenticateAs(patientA);
        transactions.executeWithoutResult(status -> jdbc.queryForObject(SETTINGS, String.class));
        SecurityContextHolder.clearContext();

        // Same pool, possibly the same physical connection: nothing carried over.
        assertThat(settingsInNewTransaction()).isEqualTo("|");
    }

    // --- the policy, as the restricted app role ------------------------------------------

    @Test
    void patientSeesOnlyTheirOwnProfile() throws SQLException {
        try (Connection app = appRole()) {
            setContext(app, patientA.getId().toString(), "PATIENT");
            assertThat(visibleProfiles(app)).isOne();
            assertThat(visible(app, patientB)).isFalse();
        }
    }

    @Test
    void adminSeesEveryProfile() throws SQLException {
        try (Connection app = appRole()) {
            setContext(app, UUID.randomUUID().toString(), "ADMIN");
            assertThat(visible(app, patientA)).isTrue();
            assertThat(visible(app, patientB)).isTrue();
        }
    }

    @Test
    void missingContextHidesEverything() throws SQLException {
        try (Connection app = appRole()) {
            app.setAutoCommit(false);
            assertThat(visibleProfiles(app)).isZero();
        }
    }

    @Test
    void patientCannotWriteSomeoneElsesProfile() throws SQLException {
        try (Connection app = appRole()) {
            setContext(app, patientA.getId().toString(), "PATIENT");
            try (PreparedStatement update = app.prepareStatement("UPDATE patient_profiles SET gender = 'y' WHERE user_id = ?")) {
                update.setObject(1, patientB.getId());
                assertThat(update.executeUpdate()).as("row invisible, so nothing updated").isZero();
            }
            User newPatient = patient();
            try (PreparedStatement insert = app.prepareStatement("INSERT INTO patient_profiles (id, user_id) VALUES (?, ?)")) {
                insert.setObject(1, Ids.newId());
                insert.setObject(2, newPatient.getId());
                assertThatThrownBy(insert::executeUpdate).hasMessageContaining("row-level security");
            }
        }
    }

    // --- helpers -------------------------------------------------------------------------

    private String settingsInNewTransaction() {
        String settings = transactions.execute(status -> jdbc.queryForObject(SETTINGS, String.class));
        return settings;
    }

    private User patient() {
        return accounts.create(new NewAccount("rls-" + UUID.randomUUID() + "@example.com", "Test", "User", null, Role.PATIENT), "rls test password");
    }

    private void authenticateAs(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwtDecoder.decode(accessTokens.issue(user))));
    }

    private static Connection appRole() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP_ROLE, APP_ROLE_PASSWORD);
    }

    /** Same statement the transaction manager runs, inside an open transaction. */
    private static void setContext(Connection app, String userId, String role) throws SQLException {
        app.setAutoCommit(false);
        try (PreparedStatement statement = app.prepareStatement(RowSecurityTransactionManager.SET_CONTEXT)) {
            statement.setString(1, userId);
            statement.setString(2, role);
            statement.execute();
        }
    }

    private int visibleProfiles(Connection app) throws SQLException {
        try (PreparedStatement query = app.prepareStatement(
                "SELECT count(*) FROM patient_profiles WHERE user_id IN (?, ?)")) {
            query.setObject(1, patientA.getId());
            query.setObject(2, patientB.getId());
            try (ResultSet rs = query.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static boolean visible(Connection app, User patient) throws SQLException {
        try (PreparedStatement query = app.prepareStatement("SELECT 1 FROM patient_profiles WHERE user_id = ?")) {
            query.setObject(1, patient.getId());
            try (ResultSet rs = query.executeQuery()) {
                return rs.next();
            }
        }
    }
}
