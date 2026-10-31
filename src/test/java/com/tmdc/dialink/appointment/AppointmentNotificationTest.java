package com.tmdc.dialink.appointment;

import com.tmdc.dialink.email.EmailMessage;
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
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The other side of an appointment is emailed about it, without health information. */
@AutoConfigureMockMvc
@Import({BookingFixtures.class, SentEmails.class})
class AppointmentNotificationTest extends IntegrationTestBase {

    private static final String REASON = "Persistent chest pain";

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

    @Autowired
    AppointmentReminders reminders;

    private User patient;
    private Provider provider;

    @BeforeEach
    void setUp() {
        patient = fixtures.account(Role.PATIENT);
        provider = fixtures.provider();
    }

    @Test
    void theProviderHearsOfARequestAndThePatientOfTheConfirmation() throws Exception {
        UUID id = book(patient, BookingFixtures.slot(3, 9, 0));

        EmailMessage request = emails.last(provider.user().getEmail());
        assertThat(request.subject()).isEqualTo("New appointment request");
        assertThat(request.body()).contains("Test Patient", "(Africa/Lagos)", "09:00");
        assertThat(emails.to(patient.getEmail())).as("nobody is told about their own action").isEmpty();

        act(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());

        assertThat(emails.last(patient.getEmail()).subject()).isEqualTo("Your appointment is confirmed");
        assertThat(emails.last(patient.getEmail()).body()).contains("Test Provider", "09:00");
    }

    @Test
    void cancellationsTellWhoeverDidNotCancel() throws Exception {
        UUID byPatient = book(patient, BookingFixtures.slot(3, 9, 0));
        act(patch("/api/v1/appointments/{id}/cancel", byPatient), patient).andExpect(status().isOk());
        assertThat(emails.last(provider.user().getEmail()).subject()).isEqualTo("Appointment cancelled");
        assertThat(emails.to(patient.getEmail())).isEmpty();

        UUID byProvider = book(patient, BookingFixtures.slot(3, 10, 0));
        act(patch("/api/v1/appointments/{id}/cancel", byProvider), provider.user()).andExpect(status().isOk());
        assertThat(emails.last(patient.getEmail()).subject()).isEqualTo("Your appointment was cancelled");

        UUID byAdmin = book(patient, BookingFixtures.slot(3, 11, 0));
        int patientBefore = emails.to(patient.getEmail()).size();
        int providerBefore = emails.to(provider.user().getEmail()).size();
        act(delete("/api/v1/appointments/{id}", byAdmin), fixtures.admin()).andExpect(status().isNoContent());
        assertThat(emails.to(patient.getEmail())).hasSize(patientBefore + 1);
        assertThat(emails.to(provider.user().getEmail())).hasSize(providerBefore + 1);
    }

    @Test
    void reschedulingAsksTheProviderToConfirmTheNewTime() throws Exception {
        UUID id = book(patient, BookingFixtures.slot(3, 9, 0));

        act(patch("/api/v1/appointments/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("startTime", BookingFixtures.slot(4, 14, 0).toString()))), patient)
                .andExpect(status().isCreated());

        EmailMessage moved = emails.last(provider.user().getEmail());
        assertThat(moved.subject()).isEqualTo("Appointment moved: please confirm the new time");
        assertThat(moved.body()).contains("09:00", "14:00");
    }

    @Test
    void anAdminBookingTellsThePatientToo() throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("providerId", provider.profileId(),
                "startTime", BookingFixtures.slot(3, 9, 0).toString(), "patientId", patient.getId()));
        act(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)),
                fixtures.admin()).andExpect(status().isCreated());

        assertThat(emails.last(patient.getEmail()).subject()).isEqualTo("An appointment was booked for you");
        assertThat(emails.last(provider.user().getEmail()).subject()).isEqualTo("New appointment request");
    }

    @Test
    void noEmailEverCarriesTheReasonOrTheSpecialty() throws Exception {
        UUID id = book(patient, BookingFixtures.slot(3, 9, 0));
        act(patch("/api/v1/appointments/{id}/confirm", id), provider.user());
        act(patch("/api/v1/appointments/{id}/cancel", id), patient);

        List<EmailMessage> all = new java.util.ArrayList<>(emails.to(patient.getEmail()));
        all.addAll(emails.to(provider.user().getEmail()));
        assertThat(all).isNotEmpty().allSatisfy(email -> assertThat(email.subject() + email.body())
                .doesNotContain(REASON, "chest", "General practice"));
    }

    @Test
    void aConfirmedAppointmentIsRemindedOnceTheDayBefore() throws Exception {
        UUID soon = book(patient, BookingFixtures.slot(3, 9, 0));
        act(patch("/api/v1/appointments/{id}/confirm", soon), provider.user()).andExpect(status().isOk());
        // Bring it inside the 24-hour window.
        Instant start = Instant.now().plus(20, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);
        jdbc.update("UPDATE appointments SET start_time = ?, end_time = ? WHERE id = ?",
                java.sql.Timestamp.from(start), java.sql.Timestamp.from(start.plus(30, ChronoUnit.MINUTES)), soon);
        int before = emails.to(patient.getEmail()).size();

        reminders.sendDue();
        reminders.sendDue();

        List<EmailMessage> after = emails.to(patient.getEmail());
        assertThat(after).hasSize(before + 1);
        assertThat(after.getLast().subject()).isEqualTo("Reminder: your appointment is coming up");
        assertThat(jdbc.queryForObject("SELECT reminder_sent_at IS NOT NULL FROM appointments WHERE id = ?", Boolean.class, soon))
                .isTrue();
    }

    @Test
    void confirmingInsideTheWindowCountsAsTheReminder() throws Exception {
        UUID id = book(patient, BookingFixtures.slot(3, 9, 0));
        Instant start = Instant.now().plus(5, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);
        jdbc.update("UPDATE appointments SET start_time = ?, end_time = ? WHERE id = ?",
                java.sql.Timestamp.from(start), java.sql.Timestamp.from(start.plus(30, ChronoUnit.MINUTES)), id);

        act(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());
        int afterConfirm = emails.to(patient.getEmail()).size();
        reminders.sendDue();

        assertThat(emails.to(patient.getEmail())).hasSize(afterConfirm);
    }

    @Test
    void requestedAndFarAwayAppointmentsAreNotReminded() throws Exception {
        book(patient, BookingFixtures.slot(3, 9, 0));
        UUID far = book(patient, BookingFixtures.slot(5, 9, 0));
        act(patch("/api/v1/appointments/{id}/confirm", far), provider.user());
        int before = emails.to(patient.getEmail()).size();

        reminders.sendDue();

        assertThat(emails.to(patient.getEmail())).hasSize(before);
    }

    private UUID book(User who, Instant start) throws Exception {
        String body = act(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("providerId", provider.profileId(),
                                "startTime", start.toString(), "reason", REASON))), who)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private ResultActions act(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, User who)
            throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, fixtures.bearer(who)));
    }
}
