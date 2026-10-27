package com.tmdc.dialink.appointment;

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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.tmdc.dialink.support.BookingFixtures.ZONE;
import static com.tmdc.dialink.support.BookingFixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** OPEN_QUESTIONS #28: booking limits, rescheduling and free slots. */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class BookingRulesApiTest extends IntegrationTestBase {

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
    class Limits {

        @Test
        void atMost90DaysAhead() throws Exception {
            book(patient, provider, slot(91, 10, 0))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:too-far-ahead"));
            book(patient, provider, slot(89, 10, 0)).andExpect(status().isCreated());
        }

        @Test
        void atMostTwoUpcomingWithOneProviderAndFiveInTotal() throws Exception {
            book(patient, provider, slot(1, 9, 0)).andExpect(status().isCreated());
            book(patient, provider, slot(1, 10, 0)).andExpect(status().isCreated());
            book(patient, provider, slot(1, 11, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:provider-booking-limit"));

            Provider second = fixtures.provider();
            Provider third = fixtures.provider();
            book(patient, second, slot(2, 9, 0)).andExpect(status().isCreated());
            book(patient, second, slot(2, 10, 0)).andExpect(status().isCreated());
            book(patient, third, slot(3, 9, 0)).andExpect(status().isCreated());
            book(patient, third, slot(3, 10, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:booking-limit"));
        }

        @Test
        void cancelledAndPastAppointmentsDoNotCount() throws Exception {
            UUID first = idOf(book(patient, provider, slot(1, 9, 0)).andExpect(status().isCreated()));
            UUID second = idOf(book(patient, provider, slot(1, 10, 0)).andExpect(status().isCreated()));

            send(patch("/api/v1/appointments/{id}/cancel", first), patient).andExpect(status().isOk());
            jdbc.update("UPDATE appointments SET start_time = now() - interval '2 hours', end_time = now() - interval '90 minutes' WHERE id = ?", second);

            book(patient, provider, slot(1, 11, 0)).andExpect(status().isCreated());
            book(patient, provider, slot(1, 12, 0)).andExpect(status().isCreated());
        }

        @Test
        void adminsAreExemptFromTheCountsButNotTheTimeRules() throws Exception {
            book(patient, provider, slot(1, 9, 0)).andExpect(status().isCreated());
            book(patient, provider, slot(1, 10, 0)).andExpect(status().isCreated());

            book(fixtures.admin(), provider, slot(1, 11, 0), patient).andExpect(status().isCreated());
            book(fixtures.admin(), provider, slot(91, 11, 0), patient)
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:too-far-ahead"));
        }

        @Test
        void aPatientCannotBeInTwoPlacesAtOnce() throws Exception {
            book(patient, provider, slot(1, 10, 0)).andExpect(status().isCreated());

            book(patient, fixtures.provider(), slot(1, 10, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:patient-overlap"));
            book(fixtures.admin(), fixtures.provider(), slot(1, 10, 0), patient)
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:patient-overlap"));
        }

        @Test
        void simultaneousBookingsByOnePatientStillStopAtFive() throws Exception {
            List<Provider> providers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                providers.add(fixtures.provider());
            }
            String token = fixtures.bearer(patient);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(providers.size())) {
                for (int i = 0; i < providers.size(); i++) {
                    String body = json.writeValueAsString(body(providers.get(i), slot(1, 9 + i, 0), null));
                    results.add(pool.submit(() -> {
                        go.await();
                        return mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, token)
                                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
                    }));
                }
                go.countDown();
                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> result : results) {
                    statuses.add(result.get(60, TimeUnit.SECONDS));
                }
                assertThat(statuses).filteredOn(s -> s == 201).hasSize(BookingLimits.MAX_ACTIVE);
                assertThat(statuses).filteredOn(s -> s == 409).hasSize(providers.size() - BookingLimits.MAX_ACTIVE);
            }
        }
    }

    @Nested
    class Rescheduling {

        private UUID id;

        @BeforeEach
        void booked() throws Exception {
            id = idOf(book(patient, provider, slot(2, 10, 0)).andExpect(status().isCreated()));
        }

        @Test
        void movesToAFreeSlotAsANewRequestedAppointmentLinkedToTheOld() throws Exception {
            send(patch("/api/v1/appointments/{id}/confirm", id), provider.user()).andExpect(status().isOk());

            String body = reschedule(patient, slot(3, 14, 0))
                    .andExpect(status().isCreated())
                    .andExpect(header().string(HttpHeaders.LOCATION, org.hamcrest.Matchers.startsWith("/api/v1/appointments/")))
                    .andExpect(jsonPath("$.status").value("REQUESTED"))
                    .andExpect(jsonPath("$.startTime").value(slot(3, 14, 0).toString()))
                    .andExpect(jsonPath("$.rescheduledFrom").value(id.toString()))
                    .andExpect(jsonPath("$.reason").value("Follow-up"))
                    .andReturn().getResponse().getContentAsString();
            UUID replacement = UUID.fromString(json.readTree(body).get("id").asString());

            send(get("/api/v1/appointments/{id}", id), patient).andExpect(jsonPath("$.status").value("CANCELLED"));
            assertThat(trail(id)).containsExactly("null>REQUESTED", "REQUESTED>CONFIRMED", "CONFIRMED>CANCELLED");
            assertThat(trail(replacement)).containsExactly("null>REQUESTED");
            // The old slot is free again.
            book(fixtures.account(Role.PATIENT), provider, slot(2, 10, 0)).andExpect(status().isCreated());
        }

        @Test
        void aTakenSlotChangesNothing() throws Exception {
            book(fixtures.account(Role.PATIENT), provider, slot(3, 9, 0)).andExpect(status().isCreated());

            reschedule(patient, slot(3, 9, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:slot-unavailable"));
            reschedule(patient, slot(91, 9, 0)).andExpect(status().isUnprocessableContent());
            reschedule(patient, slot(3, 9, 15)).andExpect(jsonPath("$.type").value("urn:dialink:problem:outside-schedule"));

            send(get("/api/v1/appointments/{id}", id), patient).andExpect(jsonPath("$.status").value("REQUESTED"));
            assertThat(trail(id)).containsExactly("null>REQUESTED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM appointments WHERE rescheduled_from = ?", Integer.class, id)).isZero();
        }

        @Test
        void theAppointmentBeingMovedDoesNotCountAgainstTheLimit() throws Exception {
            book(patient, provider, slot(2, 11, 0)).andExpect(status().isCreated());
            // Two with this provider already, the maximum; moving one of them is still allowed.
            reschedule(patient, slot(2, 10, 30)).andExpect(status().isCreated());
        }

        @Test
        void onlyItsPatientOrAnAdminBeforeItStartsAndNotToTheSameTime() throws Exception {
            reschedule(provider.user(), slot(3, 9, 0)).andExpect(status().isForbidden());
            reschedule(fixtures.account(Role.PATIENT), slot(3, 9, 0)).andExpect(status().isNotFound());
            reschedule(patient, slot(2, 10, 0))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:same-slot"));

            jdbc.update("UPDATE appointments SET start_time = now() - interval '10 minutes', end_time = now() + interval '20 minutes' WHERE id = ?", id);
            reschedule(patient, slot(3, 9, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:already-started"));
        }

        @Test
        void aCancelledAppointmentCannotBeRescheduledButAnAdminCanMoveAnActiveOne() throws Exception {
            String body = reschedule(fixtures.admin(), slot(3, 9, 0)).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            reschedule(patient, slot(3, 12, 0))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-transition"));
            assertThat(json.readTree(body).get("patient").get("id").asString()).isEqualTo(patient.getId().toString());
        }

        private ResultActions reschedule(User caller, Instant start) throws Exception {
            return send(patch("/api/v1/appointments/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("startTime", start.toString()))), caller);
        }
    }

    @Nested
    class FreeSlots {

        private final LocalDate day = LocalDate.now(ZONE).plusDays(3);

        @Test
        void listsTheScheduleMinusTakenSlotsEarliestFirst() throws Exception {
            JsonNode all = slots(patient, day, day, 100);
            assertThat(all.get("totalElements").asInt()).as("08:00 to 18:00 in 30 minutes").isEqualTo(20);
            assertThat(all.get("items").get(0).get("startTime").asString()).isEqualTo(slot(3, 8, 0).toString());
            assertThat(all.get("items").get(0).get("endTime").asString()).isEqualTo(slot(3, 8, 30).toString());

            UUID taken = idOf(book(fixtures.account(Role.PATIENT), provider, slot(3, 10, 0)).andExpect(status().isCreated()));
            JsonNode after = slots(patient, day, day, 100);
            assertThat(after.get("totalElements").asInt()).isEqualTo(19);
            List<String> starts = new ArrayList<>();
            after.get("items").forEach(item -> starts.add(item.get("startTime").asString()));
            assertThat(starts).hasSize(19).doesNotContain(slot(3, 10, 0).toString()).contains(slot(3, 10, 30).toString());
            assertThat(after.toString()).doesNotContain(taken.toString());

            jdbc.update("UPDATE appointments SET status = 'CANCELLED' WHERE id = ?", taken);
            assertThat(slots(patient, day, day, 100).get("totalElements").asInt()).isEqualTo(20);
        }

        @Test
        void pagesAndRanges() throws Exception {
            JsonNode page = slots(patient, day, day.plusDays(1), 5);
            assertThat(page.get("items").size()).isEqualTo(5);
            assertThat(page.get("totalElements").asInt()).isEqualTo(40);

            send(get("/api/v1/providers/{id}/availability", provider.profileId())
                    .param("from", day.toString()).param("to", day.plusDays(31).toString()), patient)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-range"));
            send(get("/api/v1/providers/{id}/availability", provider.profileId())
                    .param("from", day.toString()).param("to", day.minusDays(1).toString()), patient)
                    .andExpect(status().isBadRequest());
            send(get("/api/v1/providers/{id}/availability", UUID.randomUUID()), patient).andExpect(status().isNotFound());
        }

        @Test
        void onlyBookableTimesAreOffered() throws Exception {
            Instant earliest = Instant.now().plus(Duration.ofHours(2));
            for (JsonNode item : slots(patient, LocalDate.now(ZONE), LocalDate.now(ZONE).plusDays(1), 100).get("items")) {
                assertThat(Instant.parse(item.get("startTime").asString())).isAfterOrEqualTo(earliest.minusSeconds(5));
            }
            LocalDate beyond = LocalDate.now(ZONE).plusDays(92);
            assertThat(slots(patient, beyond, beyond, 100).get("totalElements").asInt()).isZero();
        }

        private JsonNode slots(User caller, LocalDate from, LocalDate to, int size) throws Exception {
            return json.readTree(send(get("/api/v1/providers/{id}/availability", provider.profileId())
                            .param("from", from.toString()).param("to", to.toString()).param("size", String.valueOf(size)), caller)
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        }
    }

    // --- helpers -------------------------------------------------------------------------

    private Map<String, Object> body(Provider provider, Instant start, User forPatient) {
        Map<String, Object> body = new HashMap<>();
        body.put("providerId", provider.profileId());
        body.put("startTime", start.toString());
        body.put("reason", "Follow-up");
        if (forPatient != null) {
            body.put("patientId", forPatient.getId());
        }
        return body;
    }

    private ResultActions book(User caller, Provider provider, Instant start) throws Exception {
        return book(caller, provider, start, null);
    }

    private ResultActions book(User caller, Provider provider, Instant start, User forPatient) throws Exception {
        return send(post("/api/v1/appointments").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body(provider, start, forPatient))), caller);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, User caller) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, fixtures.bearer(caller)));
    }

    private UUID idOf(ResultActions result) throws Exception {
        return UUID.fromString(json.readTree(result.andReturn().getResponse().getContentAsString()).get("id").asString());
    }

    private List<String> trail(UUID appointmentId) {
        return jdbc.queryForList("SELECT coalesce(old_status, 'null') || '>' || new_status FROM appointment_audit_log "
                + "WHERE appointment_id = ? ORDER BY changed_at, id", String.class, appointmentId);
    }
}
