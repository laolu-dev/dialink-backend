package com.tmdc.dialink.appointment;

import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.BookingFixtures.Provider;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Spec 10: 20 patients book the same provider and slot at the same moment. Exactly one gets
 * 201 and the other 19 get 409. Repeated 20 times per build (definition of done, item 4).
 */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class AppointmentConcurrencyTest extends IntegrationTestBase {

    private static final int THREADS = 20;

    /** One patient per thread, shared by all repetitions (each repetition books a fresh provider). */
    private static List<String> tokens;

    @Autowired
    MockMvc mvc;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @RepeatedTest(20)
    void exactlyOneOfTwentySimultaneousBookingsWins() throws Exception {
        Provider provider = fixtures.provider();
        Instant start = BookingFixtures.slot(5, 10, 0);
        String body = json.writeValueAsString(Map.of("providerId", provider.profileId(), "startTime", start.toString(),
                "reason", "Concurrency test"));
        if (tokens == null) {
            tokens = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                User patient = fixtures.account(Role.PATIENT);
                tokens.add(fixtures.bearer(patient));
            }
        }

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (String token : tokens) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, token)
                                    .contentType(MediaType.APPLICATION_JSON).content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 409).hasSize(THREADS - 1);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM appointments WHERE provider_id = ?", Integer.class,
                provider.profileId())).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM appointment_audit_log l JOIN appointments a ON a.id = l.appointment_id "
                + "WHERE a.provider_id = ?", Integer.class, provider.profileId())).as("losers leave no audit rows").isOne();
        // The patients are reused: free the winner's time and booking allowance for the next repetition.
        jdbc.update("UPDATE appointments SET status = 'CANCELLED' WHERE provider_id = ?", provider.profileId());
    }
}
