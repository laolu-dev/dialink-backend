package com.tmdc.dialink.ratelimit;

import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.ops.MaintenanceJobs;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec 10/11: rate limits trip with 429 and Retry-After, per IP and per account, across instances (database counters). */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "dialink.rate-limits.login-per-ip=8", "dialink.rate-limits.signup-per-ip=2",
        "dialink.rate-limits.refresh-per-ip=3", "dialink.rate-limits.accept-invite-per-ip=2"})
class RateLimitTest extends IntegrationTestBase {

    private static final String PASSWORD = "rate limit password";

    @Autowired
    MockMvc mvc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MaintenanceJobs maintenance;

    @Test
    void fiveLoginAttemptsPerAccountPerMinuteFromAnyIp() throws Exception {
        String email = account();
        for (int i = 0; i < 5; i++) {
            login(email, "wrong password guess " + i, randomIp()).andExpect(status().isUnauthorized());
        }
        // Spreading guesses over many IPs does not help: the account limit holds.
        login(email, PASSWORD, randomIp())
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:rate-limited"))
                .andExpect(jsonPath("$.requestId").exists());
        // Another account is unaffected.
        login(account(), PASSWORD, randomIp()).andExpect(status().isOk());
    }

    @Test
    void retryAfterIsWithinTheWindowAndTheLimitResetsAfterIt() throws Exception {
        String email = account();
        for (int i = 0; i < 5; i++) {
            login(email, "wrong", randomIp());
        }
        String retryAfter = login(email, PASSWORD, randomIp()).andReturn().getResponse().getHeader(HttpHeaders.RETRY_AFTER);
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 61);

        jdbc.update("UPDATE rate_limit_counters SET window_start = window_start - interval '61 seconds' WHERE key_hash = ?",
                OpaqueTokens.hash("LOGIN_ACCOUNT|" + email));
        login(email, PASSWORD, randomIp()).andExpect(status().isOk());
    }

    @Test
    void loginsPerIpAreLimitedAcrossAccounts() throws Exception {
        String ip = randomIp();
        for (int i = 0; i < 8; i++) {
            login(account(), PASSWORD, ip).andExpect(status().isOk());
        }
        login(account(), PASSWORD, ip).andExpect(status().isTooManyRequests());
        login(account(), PASSWORD, randomIp()).andExpect(status().isOk());
    }

    @Test
    void signupRefreshAndAcceptInviteAreLimitedPerIp() throws Exception {
        String ip = randomIp();
        for (int i = 0; i < 2; i++) {
            signup(ip).andExpect(status().isCreated());
        }
        signup(ip).andExpect(status().isTooManyRequests());

        for (int i = 0; i < 3; i++) {
            send("/api/v1/auth/refresh", Map.of("refreshToken", "bogus-" + i), ip).andExpect(status().isUnauthorized());
        }
        send("/api/v1/auth/refresh", Map.of("refreshToken", "bogus"), ip).andExpect(status().isTooManyRequests());

        for (int i = 0; i < 2; i++) {
            send("/api/v1/auth/accept-invite", Map.of("token", "bogus-" + i, "password", PASSWORD), ip)
                    .andExpect(status().isBadRequest());
        }
        send("/api/v1/auth/accept-invite", Map.of("token", "bogus", "password", PASSWORD), ip)
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void countersStoreOnlyHashesAndOldOnesArePurged() throws Exception {
        String email = account();
        login(email, PASSWORD, "198.51.100.77");
        assertThat(jdbc.queryForList("SELECT key_hash FROM rate_limit_counters", String.class))
                .contains(OpaqueTokens.hash("LOGIN_ACCOUNT|" + email), OpaqueTokens.hash("LOGIN_IP|198.51.100.77"))
                .allMatch(k -> k.matches("[0-9a-f]{64}"));

        jdbc.update("INSERT INTO rate_limit_counters VALUES (?, now() - interval '2 days', 3)", OpaqueTokens.hash("old"));
        jdbc.update("INSERT INTO idempotency_keys (key, user_id, request_hash, response_status, response_body, created_at) "
                        + "SELECT 'old-key', id, ?, 201, '{}'::jsonb, now() - interval '25 hours' FROM users LIMIT 1",
                "0".repeat(64));
        maintenance.purgeExpired();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM rate_limit_counters WHERE key_hash = ?", Integer.class,
                OpaqueTokens.hash("old"))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rate_limit_counters WHERE key_hash = ?", Integer.class,
                OpaqueTokens.hash("LOGIN_ACCOUNT|" + email))).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE key = 'old-key'", Integer.class)).isZero();
    }

    private String account() {
        String email = "rl-" + UUID.randomUUID() + "@example.com";
        accounts.create(new NewAccount(email, "Rate", "Limit", null, Role.PATIENT), PASSWORD);
        return email;
    }

    private ResultActions login(String email, String password, String ip) throws Exception {
        return send("/api/v1/auth/login", Map.of("email", email, "password", password), ip);
    }

    private ResultActions signup(String ip) throws Exception {
        return send("/api/v1/auth/signup", Map.of("email", "rl-" + UUID.randomUUID() + "@example.com", "password", PASSWORD,
                "firstName", "Rate", "lastName", "Limit"), ip);
    }

    private ResultActions send(String path, Map<String, ?> body, String ip) throws Exception {
        return mvc.perform(post(path).with(from(ip)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static String randomIp() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
    }
}
