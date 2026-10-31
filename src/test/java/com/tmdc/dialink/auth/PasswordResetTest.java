package com.tmdc.dialink.auth;

import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.support.SentEmails;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Forgotten and changed passwords end every session and are announced by email. */
@AutoConfigureMockMvc
@Import(SentEmails.class)
@TestPropertySource(properties = {"dialink.web.base-url=https://admin.example.test",
        "dialink.web.patient-base-url=https://app.example.test"})
class PasswordResetTest extends IntegrationTestBase {

    private static final String OLD = "the old password here";
    private static final String NEW = "a brand new password";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    SentEmails emails;

    @Test
    void aResetLinkSetsANewPasswordAndEndsEverySession() throws Exception {
        User patient = account(Role.PATIENT);
        JsonNode session = jsonOf(login(patient.getEmail(), OLD).andExpect(status().isOk()));

        forgot(patient.getEmail()).andExpect(status().isAccepted());
        assertThat(emails.last(patient.getEmail()).body()).contains("https://app.example.test/reset-password#token=");

        reset(emails.lastToken(patient.getEmail()), NEW).andExpect(status().isNoContent());

        login(patient.getEmail(), OLD).andExpect(status().isUnauthorized());
        login(patient.getEmail(), NEW).andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/{id}", patient.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.get("accessToken").asString()))
                .andExpect(status().isUnauthorized());
        refresh(session.get("refreshToken").asString()).andExpect(status().isUnauthorized());
        assertThat(emails.last(patient.getEmail()).subject()).isEqualTo("Your Dialink password was changed");
    }

    @Test
    void unknownAndSuspendedAddressesGetTheSameAnswerAndNoEmail() throws Exception {
        String nobody = "nobody-" + UUID.randomUUID() + "@example.com";
        User suspended = account(Role.PATIENT);
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());

        String unknown = forgot(nobody).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String blocked = forgot(suspended.getEmail()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();

        assertThat(blocked).isEqualTo(unknown);
        assertThat(emails.to(nobody)).isEmpty();
        assertThat(emails.to(suspended.getEmail())).isEmpty();
    }

    @Test
    void aLinkWorksOnceExpiresAndOnlyTheNewestWorks() throws Exception {
        User patient = account(Role.PATIENT);
        forgot(patient.getEmail());
        String first = emails.lastToken(patient.getEmail());
        forgot(patient.getEmail());
        String second = emails.lastToken(patient.getEmail());

        reset(first, NEW).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-reset-link"));
        reset(second, NEW).andExpect(status().isNoContent());
        reset(second, "yet another password").andExpect(status().isBadRequest());

        forgot(patient.getEmail());
        String expired = emails.lastToken(patient.getEmail());
        jdbc.update("UPDATE account_tokens SET expires_at = now() - interval '1 hour' WHERE user_id = ? AND used_at IS NULL"
                + " AND revoked_at IS NULL", patient.getId());
        reset(expired, "yet another password").andExpect(status().isBadRequest());
    }

    @Test
    void aVerificationLinkIsNotAResetLink() throws Exception {
        String email = "signup-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", OLD,
                                "firstName", "Ada", "lastName", "Obi"))))
                .andExpect(status().isCreated());

        reset(emails.lastToken(email), NEW).andExpect(status().isBadRequest());
    }

    @Test
    void resettingConfirmsTheAddressBecauseTheLinkReachedTheInbox() throws Exception {
        String email = "signup-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", OLD,
                                "firstName", "Ada", "lastName", "Obi"))))
                .andExpect(status().isCreated());

        forgot(email);
        reset(emails.lastToken(email), NEW).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE email = ?", Boolean.class, email))
                .isTrue();
    }

    @Test
    void providersAndAdminsGetALinkToTheWebAppAndStillNeedTheirAuthenticator() throws Exception {
        User provider = account(Role.PROVIDER);
        forgot(provider.getEmail());
        assertThat(emails.last(provider.getEmail()).body()).contains("https://admin.example.test/reset-password#token=");

        reset(emails.lastToken(provider.getEmail()), NEW).andExpect(status().isNoContent());

        login(provider.getEmail(), NEW).andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.mfaRequired").exists());
    }

    @Test
    void changingThePasswordNeedsTheCurrentOneAndReplacesEverySession() throws Exception {
        User patient = account(Role.PATIENT);
        JsonNode other = jsonOf(login(patient.getEmail(), OLD));
        JsonNode current = jsonOf(login(patient.getEmail(), OLD));
        String bearer = "Bearer " + current.get("accessToken").asString();

        change(bearer, "not the password", NEW).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:wrong-password"));

        JsonNode renewed = jsonOf(change(bearer, OLD, NEW).andExpect(status().isOk()));

        mvc.perform(get("/api/v1/users/{id}", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnauthorized());
        refresh(other.get("refreshToken").asString()).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/{id}", patient.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + renewed.get("accessToken").asString()))
                .andExpect(status().isOk());
        refresh(renewed.get("refreshToken").asString()).andExpect(status().isOk());
        login(patient.getEmail(), NEW).andExpect(status().isOk());
        assertThat(emails.last(patient.getEmail()).subject()).isEqualTo("Your Dialink password was changed");
    }

    @Test
    void theNewPasswordMustMeetThePolicyAndIsNeverEchoed() throws Exception {
        User patient = account(Role.PATIENT);
        forgot(patient.getEmail());
        String token = emails.lastToken(patient.getEmail());

        reset(token, "short-pw").andExpect(status().isBadRequest())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("short-pw", token));
        reset(token, NEW).andExpect(status().isNoContent());
    }

    private JsonNode jsonOf(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private User account(Role role) {
        return accounts.create(new NewAccount("pw-" + UUID.randomUUID() + "@example.com", "Test", "User", null, role), OLD);
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private ResultActions forgot(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email))));
    }

    private ResultActions reset(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("token", token, "password", password))));
    }

    private ResultActions change(String bearer, String current, String replacement) throws Exception {
        return mvc.perform(post("/api/v1/auth/change-password").header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("currentPassword", current, "newPassword", replacement))));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("refreshToken", refreshToken))));
    }
}
