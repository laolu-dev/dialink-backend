package com.tmdc.dialink.appointment;

import com.tmdc.dialink.controllers.AppointmentController;
import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.BookingFixtures.Provider;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.tmdc.dialink.support.BookingFixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 6: booking, idempotency, the lifecycle with its audit trail, and who sees what (spec 7, 8). */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class AppointmentApiTest extends IntegrationTestBase {

    private static final String REASON = "Recurring migraines since March";

    @Autowired
    MockMvc mvc;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    private User patient;
    private Provider provider;

    @BeforeEach
    void setUp() {
        patient = fixtures.account(Role.PATIENT);
        provider = fixtures.provider();
    }

    @Nested
    class Booking {

        @Test
        void patientBooksASlotAndTheEndFollowsTheSchedule() throws Exception {
            Instant start = slot(1, 10, 30);
            book(patient, body(start))
                    .andExpect(status().isCreated())
                    .andExpect(header().string(HttpHeaders.LOCATION, org.hamcrest.Matchers.startsWith("/api/v1/appointments/")))
                    .andExpect(header().doesNotExist(AppointmentController.REPLAYED_HEADER))
                    .andExpect(jsonPath("$.status").value("REQUESTED"))
                    .andExpect(jsonPath("$.startTime").value(start.toString()))
                    .andExpect(jsonPath("$.endTime").value(start.plus(30, ChronoUnit.MINUTES).toString()))
                    .andExpect(jsonPath("$.reason").value(REASON))
                    .andExpect(jsonPath("$.patient.id").value(patient.getId().toString()))
                    .andExpect(jsonPath("$.patient.lastName").value("Patient"))
                    .andExpect(jsonPath("$.provider.id").value(provider.profileId().toString()))
                    .andExpect(jsonPath("$.provider.specialty").value("General practice"));
        }

        @Test
        void startTimeMayBeGivenWithAnyOffset() throws Exception {
            Instant start = slot(1, 9, 0);
            Map<String, Object> body = body(start);
            body.put("startTime", start.atOffset(java.time.ZoneOffset.ofHours(-5)).toString());
            book(patient, body).andExpect(status().isCreated()).andExpect(jsonPath("$.startTime").value(start.toString()));
        }

        @Test
        void theReasonIsCiphertextAtRest() throws Exception {
            UUID id = idOf(book(patient, body(slot(1, 11, 0))).andExpect(status().isCreated()));

            byte[] stored = jdbc.queryForObject("SELECT reason FROM appointments WHERE id = ?", byte[].class, id);
            assertThat(stored[0]).isEqualTo((byte) 1);
            assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain("migraine", "March");
        }

        @Test
        void bookingWritesTheFirstAuditRowWithRequestIdAndIp() throws Exception {
            UUID id = idOf(mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient))
                            .header("X-Request-Id", "req-book-1").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(body(slot(1, 12, 0)))))
                    .andExpect(status().isCreated()));

            Map<String, Object> audit = jdbc.queryForMap(
                    "SELECT old_status, new_status, changed_by, request_id, host(ip_address) AS ip FROM appointment_audit_log WHERE appointment_id = ?", id);
            assertThat(audit.get("old_status")).isNull();
            assertThat(audit.get("new_status")).isEqualTo("REQUESTED");
            assertThat(audit.get("changed_by")).isEqualTo(patient.getId());
            assertThat(audit.get("request_id")).isEqualTo("req-book-1");
            assertThat(audit.get("ip")).isEqualTo("127.0.0.1");
        }

        @Test
        void aTakenSlotIs409AndFreesUpWhenCancelled() throws Exception {
            Instant start = slot(1, 14, 0);
            UUID first = idOf(book(patient, body(start)).andExpect(status().isCreated()));
            User other = fixtures.account(Role.PATIENT);

            book(other, body(start))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:slot-unavailable"));
            // Back-to-back is fine: ranges are half-open.
            book(other, body(start.plus(30, ChronoUnit.MINUTES))).andExpect(status().isCreated());

            send(patch("/api/v1/appointments/{id}/cancel", first), patient).andExpect(status().isOk());
            book(other, body(start)).andExpect(status().isCreated());
        }

        @Test
        void startMustBeInTheFutureAndOnTheSchedule() throws Exception {
            book(patient, body(Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:start-in-past"));
            book(patient, body(slot(1, 10, 15)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:outside-schedule"));
            book(patient, body(slot(1, 18, 0)))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:outside-schedule"));
            book(patient, body(slot(1, 7, 30)))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:outside-schedule"));
        }

        @Test
        void unknownOrSuspendedProvidersCannotBeBooked() throws Exception {
            Map<String, Object> unknown = body(slot(1, 10, 0));
            unknown.put("providerId", UUID.randomUUID());
            book(patient, unknown).andExpect(jsonPath("$.type").value("urn:dialink:problem:unknown-provider"));

            jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", provider.user().getId());
            book(patient, body(slot(1, 10, 0)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:unknown-provider"));
        }

        @Test
        void patientsBookOnlyForThemselves() throws Exception {
            User other = fixtures.account(Role.PATIENT);
            Map<String, Object> forOther = body(slot(1, 10, 0));
            forOther.put("patientId", other.getId());
            book(patient, forOther).andExpect(status().isForbidden());

            Map<String, Object> forSelf = body(slot(1, 10, 0));
            forSelf.put("patientId", patient.getId());
            book(patient, forSelf).andExpect(status().isCreated());
        }

        @Test
        void adminsBookForANamedActivePatient() throws Exception {
            book(fixtures.admin(), body(slot(1, 10, 0)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:patient-required"));

            Map<String, Object> forProvider = body(slot(1, 10, 0));
            forProvider.put("patientId", provider.user().getId());
            book(fixtures.admin(), forProvider).andExpect(jsonPath("$.type").value("urn:dialink:problem:not-a-patient"));

            Map<String, Object> forPatient = body(slot(1, 10, 0));
            forPatient.put("patientId", patient.getId());
            UUID id = idOf(book(fixtures.admin(), forPatient)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.patient.id").value(patient.getId().toString())));
            assertThat(jdbc.queryForObject("SELECT changed_by FROM appointment_audit_log WHERE appointment_id = ?", UUID.class, id))
                    .isEqualTo(fixtures.admin().getId());
        }

        @Test
        void providersCannotBook() throws Exception {
            book(provider.user(), body(slot(1, 10, 0))).andExpect(status().isForbidden());
        }

        @Test
        void invalidBodiesAre400WithoutEchoingTheReason() throws Exception {
            Map<String, Object> unknownField = body(slot(1, 10, 0));
            unknownField.put("endTime", slot(1, 11, 0).toString());
            book(patient, unknownField).andExpect(status().isBadRequest());

            Map<String, Object> longReason = body(slot(1, 10, 0));
            longReason.put("reason", "Chest pain ".repeat(100));
            book(patient, longReason)
                    .andExpect(status().isBadRequest())
                    .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("Chest pain"));

            Map<String, Object> noProvider = body(slot(1, 10, 0));
            noProvider.remove("providerId");
            book(patient, noProvider).andExpect(status().isBadRequest());
        }
    }

    @Nested
    class Idempotency {

        @Test
        void sameKeyAndBodyReturnsTheOriginalWithoutBookingAgain() throws Exception {
            String key = UUID.randomUUID().toString();
            Map<String, Object> body = body(slot(2, 10, 0));
            String first = book(patient, body, key).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

            String replay = book(patient, body, key)
                    .andExpect(status().isCreated())
                    .andExpect(header().string(AppointmentController.REPLAYED_HEADER, "true"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(json.readTree(replay).get("id")).isEqualTo(json.readTree(first).get("id"));
            assertThat(json.readTree(replay).get("reason").asString()).isEqualTo(REASON);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM appointments WHERE provider_id = ?", Integer.class,
                    provider.profileId())).isOne();
        }

        @Test
        void theStoredRecordHoldsNoPhi() throws Exception {
            String key = UUID.randomUUID().toString();
            UUID id = idOf(book(patient, body(slot(2, 10, 0)), key).andExpect(status().isCreated()));

            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT request_hash, response_status, response_body::text AS body FROM idempotency_keys WHERE user_id = ? AND key = ?",
                    patient.getId(), key);
            assertThat(row.get("response_status")).isEqualTo(201);
            assertThat(json.readTree((String) row.get("body")).get("appointmentId").asString()).isEqualTo(id.toString());
            assertThat((String) row.get("body")).doesNotContain("migraine");
            assertThat((String) row.get("request_hash")).matches("[0-9a-f]{64}");
        }

        @Test
        void sameKeyWithADifferentRequestIs422() throws Exception {
            String key = UUID.randomUUID().toString();
            book(patient, body(slot(2, 10, 0)), key).andExpect(status().isCreated());

            Map<String, Object> otherReason = body(slot(2, 10, 0));
            otherReason.put("reason", "Something else");
            book(patient, otherReason, key)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:idempotency-key-reused"));
            book(patient, body(slot(2, 11, 0)), key).andExpect(status().isUnprocessableContent());
        }

        @Test
        void keysBelongToOneUser() throws Exception {
            String key = UUID.randomUUID().toString();
            book(patient, body(slot(2, 10, 0)), key).andExpect(status().isCreated());
            book(fixtures.account(Role.PATIENT), body(slot(2, 11, 0)), key)
                    .andExpect(status().isCreated())
                    .andExpect(header().doesNotExist(AppointmentController.REPLAYED_HEADER));
        }

        @Test
        void keysExpireAfter24Hours() throws Exception {
            String key = UUID.randomUUID().toString();
            book(patient, body(slot(2, 10, 0)), key).andExpect(status().isCreated());
            jdbc.update("UPDATE idempotency_keys SET created_at = now() - interval '24 hours 1 minute' WHERE user_id = ? AND key = ?",
                    patient.getId(), key);

            // A different request with the old key is now simply a new request.
            book(patient, body(slot(2, 11, 0)), key)
                    .andExpect(status().isCreated())
                    .andExpect(header().doesNotExist(AppointmentController.REPLAYED_HEADER));
        }

        @Test
        void aFailedAttemptStoresNothingSoTheRetryRuns() throws Exception {
            String key = UUID.randomUUID().toString();
            Map<String, Object> offGrid = body(slot(2, 10, 10));
            book(patient, offGrid, key).andExpect(status().isUnprocessableContent());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE user_id = ? AND key = ?",
                    Integer.class, patient.getId(), key)).isZero();
            book(patient, body(slot(2, 10, 0)), key).andExpect(status().isCreated());
        }

        @Test
        void malformedKeysAre400() throws Exception {
            book(patient, body(slot(2, 10, 0)), "has spaces in it").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-idempotency-key"));
            book(patient, body(slot(2, 10, 0)), "k".repeat(129)).andExpect(status().isBadRequest());
        }
    }

    @Nested
    class Lifecycle {

        private UUID id;

        @BeforeEach
        void booked() throws Exception {
            id = idOf(book(patient, body(slot(3, 10, 0))).andExpect(status().isCreated()));
        }

        @Test
        void theProviderConfirmsOnceAndEveryChangeIsAudited() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CONFIRMED"));
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user())
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-transition"));
            send(patch("/api/v1/appointments/{id}/cancel", id), patient).andExpect(status().isOk());

            assertThat(auditTrail()).containsExactly("null>REQUESTED", "REQUESTED>CONFIRMED", "CONFIRMED>CANCELLED");
            assertThat(jdbc.queryForList("SELECT changed_by FROM appointment_audit_log WHERE appointment_id = ? ORDER BY changed_at, id",
                    UUID.class, id)).containsExactly(patient.getId(), provider.user().getId(), patient.getId());
        }

        @Test
        void onlyTheAppointmentsOwnProviderOrAnAdminConfirms() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), fixtures.provider().user()).andExpect(status().isNotFound());
            send(patch("/api/v1/appointments/{id}/confirm", id), patient).andExpect(status().isForbidden());
            send(patch("/api/v1/appointments/{id}/confirm", id), fixtures.admin()).andExpect(status().isOk());
            assertThat(auditTrail()).containsExactly("null>REQUESTED", "REQUESTED>CONFIRMED");
        }

        @Test
        void completingOrNoShowWaitsUntilTheAppointmentHasStarted() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());
            send(patch("/api/v1/appointments/{id}/complete", id), provider.user())
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:not-started"));

            startedAnHourAgo();
            send(patch("/api/v1/appointments/{id}/complete", id), patient).andExpect(status().isForbidden());
            send(patch("/api/v1/appointments/{id}/complete", id), provider.user())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("COMPLETED"));
            send(patch("/api/v1/appointments/{id}/no-show", id), provider.user())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-transition"));
            send(patch("/api/v1/appointments/{id}/cancel", id), patient).andExpect(status().isConflict());
        }

        @Test
        void noShowIsOnlyForConfirmedAppointments() throws Exception {
            startedAnHourAgo();
            send(patch("/api/v1/appointments/{id}/no-show", id), provider.user())
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-transition"));
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());
            send(patch("/api/v1/appointments/{id}/no-show", id), provider.user())
                    .andExpect(jsonPath("$.status").value("NO_SHOW"));
        }

        @Test
        void aPatientDeletesARequestedAppointmentWhichIsCancelledAndHidden() throws Exception {
            send(delete("/api/v1/appointments/{id}", id), patient).andExpect(status().isNoContent());

            Map<String, Object> row = jdbc.queryForMap("SELECT status, deleted_at FROM appointments WHERE id = ?", id);
            assertThat(row.get("status")).isEqualTo("CANCELLED");
            assertThat(row.get("deleted_at")).isNotNull();
            assertThat(auditTrail()).containsExactly("null>REQUESTED", "REQUESTED>CANCELLED");
            send(get("/api/v1/appointments/{id}", id), patient).andExpect(status().isNotFound());
            send(get("/api/v1/appointments/user/{userId}", patient.getId()), patient).andExpect(jsonPath("$.totalElements").value(0));
            send(delete("/api/v1/appointments/{id}", id), patient).andExpect(status().isNotFound());
            // The slot is free again.
            book(fixtures.account(Role.PATIENT), body(slot(3, 10, 0))).andExpect(status().isCreated());
        }

        @Test
        void aPatientCannotDeleteOnceConfirmedButAnAdminCan() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());
            send(delete("/api/v1/appointments/{id}", id), patient)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:not-deletable"));
            send(delete("/api/v1/appointments/{id}", id), provider.user()).andExpect(status().isForbidden());

            send(delete("/api/v1/appointments/{id}", id), fixtures.admin()).andExpect(status().isNoContent());
            assertThat(auditTrail()).containsExactly("null>REQUESTED", "REQUESTED>CONFIRMED", "CONFIRMED>CANCELLED");
        }

        @Test
        void deletingAFinishedAppointmentKeepsItsStatusButIsStillAudited() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());
            startedAnHourAgo();
            send(patch("/api/v1/appointments/{id}/complete", id), provider.user()).andExpect(status().isOk());

            send(delete("/api/v1/appointments/{id}", id), fixtures.admin()).andExpect(status().isNoContent());
            assertThat(jdbc.queryForObject("SELECT status FROM appointments WHERE id = ?", String.class, id)).isEqualTo("COMPLETED");
            assertThat(auditTrail()).endsWith("CONFIRMED>COMPLETED", "COMPLETED>COMPLETED");
        }

        private void startedAnHourAgo() {
            jdbc.update("UPDATE appointments SET start_time = now() - interval '1 hour', end_time = now() - interval '30 minutes' WHERE id = ?", id);
        }

        private List<String> auditTrail() {
            return jdbc.queryForList("SELECT coalesce(old_status, 'null') || '>' || new_status FROM appointment_audit_log "
                    + "WHERE appointment_id = ? ORDER BY changed_at, id", String.class, id);
        }
    }

    @Nested
    class Visibility {

        private UUID id;

        @BeforeEach
        void booked() throws Exception {
            id = idOf(book(patient, body(slot(4, 10, 0))).andExpect(status().isCreated()));
        }

        @Test
        void participantsAndAdminsSeeTheAppointment() throws Exception {
            for (User caller : new User[]{patient, provider.user(), fixtures.admin()}) {
                send(get("/api/v1/appointments/{id}", id), caller)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.reason").value(REASON));
            }
        }

        @Test
        void anotherPatientsAppointmentLooksExactlyLikeAnUnknownOne() throws Exception {
            User intruder = fixtures.account(Role.PATIENT);
            JsonNode someoneElses = problem(send(get("/api/v1/appointments/{id}", id), intruder));
            JsonNode nobodys = problem(send(get("/api/v1/appointments/{id}", UUID.randomUUID()), intruder));

            for (String field : new String[]{"type", "title", "status", "detail"}) {
                assertThat(someoneElses.get(field)).as(field).isEqualTo(nobodys.get(field));
            }
            assertThat(someoneElses.get("status").asInt()).isEqualTo(404);
            send(patch("/api/v1/appointments/{id}/cancel", id), intruder).andExpect(status().isNotFound());
            send(delete("/api/v1/appointments/{id}", id), intruder).andExpect(status().isNotFound());
            send(get("/api/v1/appointments/{id}", id), fixtures.provider().user()).andExpect(status().isNotFound());
        }

        @Test
        void usersListTheirOwnAppointmentsOnly() throws Exception {
            send(get("/api/v1/appointments/user/{userId}", patient.getId()), patient)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(id.toString()));
            send(get("/api/v1/appointments/user/{userId}", provider.user().getId()), provider.user())
                    .andExpect(jsonPath("$.items[0].id").value(id.toString()));

            User intruder = fixtures.account(Role.PATIENT);
            send(get("/api/v1/appointments/user/{userId}", patient.getId()), intruder).andExpect(status().isNotFound());
            send(get("/api/v1/appointments/user/{userId}", patient.getId()), provider.user()).andExpect(status().isNotFound());
            send(get("/api/v1/appointments/user/{userId}", provider.user().getId()), fixtures.provider().user())
                    .andExpect(status().isNotFound());
        }

        @Test
        void adminsListAnyonesAndEveryAppointment() throws Exception {
            send(get("/api/v1/appointments/user/{userId}", provider.user().getId()), fixtures.admin())
                    .andExpect(jsonPath("$.totalElements").value(1));
            send(get("/api/v1/appointments/user/{userId}", UUID.randomUUID()), fixtures.admin()).andExpect(status().isNotFound());
            send(get("/api/v1/appointments").param("size", "1"), fixtures.admin())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.size").value(1))
                    .andExpect(jsonPath("$.totalElements").isNumber());
            send(get("/api/v1/appointments"), patient).andExpect(status().isForbidden());
            send(get("/api/v1/appointments"), provider.user()).andExpect(status().isForbidden());
            send(get("/api/v1/appointments").param("size", "101"), fixtures.admin()).andExpect(status().isBadRequest());
        }

        @Test
        void theTreatingProviderReadsButNeverWritesThePatientsProfile() throws Exception {
            send(put("/api/v1/users/{id}/patient-profile", patient.getId()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"gender\":\"female\",\"address\":\"3 Broad Street\"}"), patient).andExpect(status().isCreated());

            send(get("/api/v1/users/{id}/patient-profile", patient.getId()), provider.user())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.address").value("3 Broad Street"));
            send(put("/api/v1/users/{id}/patient-profile", patient.getId()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"gender\":\"male\"}"), provider.user()).andExpect(status().isForbidden());
            send(get("/api/v1/users/{id}/patient-profile", patient.getId()), fixtures.provider().user())
                    .andExpect(status().isNotFound());

            // Once the only appointment is cancelled, the access ends.
            send(patch("/api/v1/appointments/{id}/cancel", id), patient).andExpect(status().isOk());
            send(get("/api/v1/users/{id}/patient-profile", patient.getId()), provider.user())
                    .andExpect(status().isNotFound());
        }
    }

    // --- helpers -------------------------------------------------------------------------

    private Map<String, Object> body(Instant start) {
        Map<String, Object> body = new HashMap<>();
        body.put("providerId", provider.profileId());
        body.put("startTime", start.toString());
        body.put("reason", REASON);
        return body;
    }

    private ResultActions book(User caller, Map<String, Object> body) throws Exception {
        return book(caller, body, null);
    }

    private ResultActions book(User caller, Map<String, Object> body, String idempotencyKey) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/appointments")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (idempotencyKey != null) {
            request.header(IdempotencyService.HEADER, idempotencyKey);
        }
        return send(request, caller);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, User caller) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, fixtures.bearer(caller)));
    }

    private UUID idOf(ResultActions result) throws Exception {
        return UUID.fromString(json.readTree(result.andReturn().getResponse().getContentAsString()).get("id").asString());
    }

    private JsonNode problem(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
