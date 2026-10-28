package com.tmdc.dialink.auth;

import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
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

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OPEN_QUESTIONS #15, option c: an access token stops working the moment its account is
 * suspended, deleted or changes role, or its sessions are ended, not when it expires. Tokens
 * issued and revoked within the same second are covered too (token version, not timestamps).
 */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class LiveAccountCheckTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Test
    void suspensionEndsAnIssuedAccessTokenAtOnce() throws Exception {
        User patient = fixtures.account(Role.PATIENT);
        String token = fixtures.bearer(patient);
        me(patient, token).andExpect(status().isOk());

        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", patient.getId());
        me(patient, token).andExpect(status().isUnauthorized());

        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", patient.getId());
        me(patient, token).andExpect(status().isOk());
    }

    @Test
    void deletionAndRoleChangesEndIt() throws Exception {
        User admin = fixtures.account(Role.ADMIN);
        String token = fixtures.bearer(admin);
        mvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk());

        // Demoted: the old ADMIN token must not keep admin powers.
        jdbc.update("UPDATE users SET role = 'PATIENT' WHERE id = ?", admin.getId());
        mvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isUnauthorized());

        User patient = fixtures.account(Role.PATIENT);
        String patientToken = fixtures.bearer(patient);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", patient.getId());
        me(patient, patientToken).andExpect(status().isUnauthorized());
    }

    @Test
    void signingOutEverywhereEndsAccessTokensTooButNotLaterOnes() throws Exception {
        User patient = fixtures.account(Role.PATIENT);
        String before = fixtures.bearer(patient);

        mvc.perform(post("/api/v1/auth/logout-all").header(HttpHeaders.AUTHORIZATION, before)).andExpect(status().isNoContent());

        me(patient, before).andExpect(status().isUnauthorized());
        String after = "Bearer " + json.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", patient.getEmail(), "password", BookingFixtures.PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("accessToken").asString();
        me(patient, after).andExpect(status().isOk());
    }

    @Test
    void anAdminMfaResetEndsTheProvidersAccessToken() throws Exception {
        User provider = fixtures.account(Role.PROVIDER);
        String token = fixtures.bearer(provider);
        me(provider, token).andExpect(status().isOk());

        mvc.perform(post("/api/v1/users/{id}/mfa/reset", provider.getId())
                        .header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.admin())))
                .andExpect(status().isNoContent());
        me(provider, token).andExpect(status().isUnauthorized());
    }


    private ResultActions me(User user, String token) throws Exception {
        return mvc.perform(get("/api/v1/users/{id}", user.getId()).header(HttpHeaders.AUTHORIZATION, token));
    }
}
