package com.tmdc.dialink.account;

import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.BookingFixtures.Provider;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.support.SentEmails;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Admins suspend, reactivate and deactivate accounts; the effects are immediate and audited. */
@AutoConfigureMockMvc
@Import({BookingFixtures.class, SentEmails.class})
class AccountStatusTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    SentEmails emails;

    private User admin;
    private User patient;
    private Provider provider;

    @BeforeEach
    void setUp() {
        admin = fixtures.admin();
        patient = fixtures.account(Role.PATIENT);
        provider = fixtures.provider();
    }

    @Test
    void suspendingAProviderEndsTheirAccessAndCancelsTheirUpcomingAppointments() throws Exception {
        String providerToken = fixtures.bearer(provider.user());
        UUID requested = book(BookingFixtures.slot(3, 9, 0));
        UUID confirmed = book(BookingFixtures.slot(3, 10, 0));
        as(patch("/api/v1/appointments/{id}/confirm", confirmed), provider.user()).andExpect(status().isOk());
        int providerEmails = emails.to(provider.user().getEmail()).size();

        as(post("/api/v1/users/{id}/suspend", provider.user().getId()), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.cancelledAppointments").value(2));

        mvc.perform(get("/api/v1/users/{id}", provider.user().getId()).header(HttpHeaders.AUTHORIZATION, providerToken))
                .andExpect(status().isUnauthorized());
        login(provider.user().getEmail()).andExpect(status().isUnauthorized());
        as(get("/api/v1/providers/{id}", provider.profileId()), patient).andExpect(status().isNotFound());
        for (UUID id : new UUID[]{requested, confirmed}) {
            as(get("/api/v1/appointments/{id}", id), patient).andExpect(jsonPath("$.status").value("CANCELLED"));
            assertThat(jdbc.queryForObject("SELECT changed_by FROM appointment_audit_log WHERE appointment_id = ?"
                    + " AND new_status = 'CANCELLED'", UUID.class, id)).isEqualTo(admin.getId());
        }
        assertThat(emails.last(patient.getEmail()).body()).contains("no longer available");
        assertThat(emails.to(provider.user().getEmail())).as("the suspended provider is not emailed").hasSize(providerEmails);
    }

    @Test
    void suspendingAPatientTellsTheProvider() throws Exception {
        book(BookingFixtures.slot(3, 9, 0));

        as(post("/api/v1/users/{id}/suspend", patient.getId()), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledAppointments").value(1));

        assertThat(emails.last(provider.user().getEmail()).body()).contains("was cancelled by Dialink");
    }

    @Test
    void anAppointmentAlreadyUnderWayIsLeftAlone() throws Exception {
        UUID id = book(BookingFixtures.slot(3, 9, 0));
        Instant start = Instant.now().minus(10, ChronoUnit.MINUTES);
        jdbc.update("UPDATE appointments SET status = 'CONFIRMED', start_time = ?, end_time = ? WHERE id = ?",
                Timestamp.from(start), Timestamp.from(start.plus(30, ChronoUnit.MINUTES)), id);

        as(post("/api/v1/users/{id}/suspend", provider.user().getId()), admin)
                .andExpect(jsonPath("$.cancelledAppointments").value(0));

        assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, id)).isEqualTo("CONFIRMED");
    }

    @Test
    void aSuspendedAccountCanBeReactivatedButADeactivatedOneCannot() throws Exception {
        UUID id = patient.getId();
        as(post("/api/v1/users/{id}/reactivate", id), admin).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-status-change"));
        as(post("/api/v1/users/{id}/suspend", id), admin).andExpect(status().isOk());
        as(post("/api/v1/users/{id}/suspend", id), admin).andExpect(status().isConflict());
        as(post("/api/v1/users/{id}/reactivate", id), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        login(patient.getEmail()).andExpect(status().isOk());

        as(post("/api/v1/users/{id}/deactivate", id), admin).andExpect(status().isOk());
        as(post("/api/v1/users/{id}/reactivate", id), admin).andExpect(status().isConflict());
        as(post("/api/v1/users/{id}/deactivate", id), admin).andExpect(status().isConflict());
        login(patient.getEmail()).andExpect(status().isUnauthorized());

        as(get("/api/v1/users/{id}/status-history", id), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.items[0].newStatus").value("DEACTIVATED"))
                .andExpect(jsonPath("$.items[0].changedBy").value(admin.getId().toString()))
                .andExpect(jsonPath("$.items[2].oldStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.items[2].newStatus").value("SUSPENDED"));
    }

    @Test
    void anUnacceptedInviteCanBeWithdrawnByDeactivating() throws Exception {
        String created = as(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", "left-" + UUID.randomUUID() + "@example.com",
                                "firstName", "Ngozi", "lastName", "Eze", "role", "PROVIDER"))), admin)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(created).get("invite").get("token").asString();
        String id = json.readTree(created).get("user").get("id").asString();

        as(post("/api/v1/users/{id}/deactivate", id), admin).andExpect(status().isOk());

        mvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", BookingFixtures.PASSWORD))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminsCannotChangeTheirOwnStatusAndOthersCannotChangeAnyone() throws Exception {
        as(post("/api/v1/users/{id}/suspend", admin.getId()), admin).andExpect(status().isForbidden());
        as(post("/api/v1/users/{id}/deactivate", admin.getId()), admin).andExpect(status().isForbidden());
        as(post("/api/v1/users/{id}/suspend", patient.getId()), provider.user()).andExpect(status().isForbidden());
        as(post("/api/v1/users/{id}/suspend", provider.user().getId()), patient).andExpect(status().isForbidden());
        as(get("/api/v1/users/{id}/status-history", patient.getId()), patient).andExpect(status().isForbidden());
        as(post("/api/v1/users/{id}/suspend", UUID.randomUUID()), admin).andExpect(status().isNotFound());
    }

    @Test
    void theStatusAuditLogIsAppendOnly() throws Exception {
        as(post("/api/v1/users/{id}/suspend", patient.getId()), admin).andExpect(status().isOk());

        assertThatThrownBy(() -> jdbc.update("UPDATE account_status_audit_log SET new_status = 'ACTIVE' WHERE user_id = ?",
                patient.getId())).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM account_status_audit_log WHERE user_id = ?", patient.getId()))
                .hasMessageContaining("append-only");
    }

    private UUID book(Instant start) throws Exception {
        String body = as(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("providerId", provider.profileId(),
                                "startTime", start.toString()))), patient)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private ResultActions login(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", BookingFixtures.PASSWORD))));
    }

    private ResultActions as(MockHttpServletRequestBuilder request, User who) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, fixtures.bearer(who)));
    }
}
