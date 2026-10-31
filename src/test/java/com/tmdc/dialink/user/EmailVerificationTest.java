package com.tmdc.dialink.user;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.BookingFixtures.Provider;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.support.SentEmails;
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
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Patients confirm their address before booking (OPEN_QUESTIONS #22). */
@AutoConfigureMockMvc
@Import({BookingFixtures.class, SentEmails.class})
@TestPropertySource(properties = "dialink.web.patient-base-url=https://app.example.test/")
class EmailVerificationTest extends IntegrationTestBase {

    private static final String PASSWORD = "verification test password";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    @Autowired
    AccessTokenService accessTokens;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    SentEmails emails;

    @Test
    void signupEmailsAVerificationLinkAndBookingWaitsForIt() throws Exception {
        String email = uniqueEmail();
        User patient = signUp(email);
        assertThat(patient.isEmailVerified()).isFalse();

        EmailMessage sent = emails.last(email);
        assertThat(sent.subject()).isEqualTo("Confirm your email address for Dialink");
        assertThat(sent.body()).contains("https://app.example.test/verify-email#token=");

        Provider provider = fixtures.provider();
        book(patient, provider).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:email-not-verified"));
        // Signing in and browsing work meanwhile.
        mvc.perform(get("/api/v1/providers").header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/{id}", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(jsonPath("$.emailVerified").value(false));

        verify(emails.lastToken(email)).andExpect(status().isNoContent());

        assertThat(users.findById(patient.getId()).orElseThrow().isEmailVerified()).isTrue();
        book(patient, provider).andExpect(status().isCreated());
    }

    @Test
    void aLinkWorksOnceAndOnlyTheNewestOneWorks() throws Exception {
        String email = uniqueEmail();
        User patient = signUp(email);
        String first = emails.lastToken(email);

        mvc.perform(post("/api/v1/auth/verify-email/resend").header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isNoContent());
        String second = emails.lastToken(email);

        verify(first).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-verification-link"));
        verify(second).andExpect(status().isNoContent());
        verify(second).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/verify-email/resend").header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isConflict());
    }

    @Test
    void anExpiredLinkIsRejectedLikeAnUnknownOne() throws Exception {
        String email = uniqueEmail();
        signUp(email);
        jdbc.update("UPDATE account_tokens SET expires_at = now() - interval '1 second' WHERE user_id = "
                + "(SELECT id FROM users WHERE email = ?)", email);

        String expired = verify(emails.lastToken(email)).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        String unknown = verify("not-a-real-token").andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(expired).get("detail")).isEqualTo(json.readTree(unknown).get("detail"));
    }

    @Test
    void theTokenIsStoredHashedAndTheEmailBodyEncrypted() throws Exception {
        String email = uniqueEmail();
        signUp(email);
        String token = emails.lastToken(email);

        byte[] body = jdbc.queryForObject("SELECT body FROM email_outbox WHERE recipient = ?", byte[].class, email);
        assertThat(new String(body, StandardCharsets.ISO_8859_1)).doesNotContain(token, "verify-email");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_tokens WHERE token_hash = ?", Integer.class, token))
                .isZero();
    }

    @Test
    void adminsBookForAnUnverifiedPatient() throws Exception {
        User patient = signUp(uniqueEmail());
        Provider provider = fixtures.provider();

        mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, bearer(fixtures.admin()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("providerId", provider.profileId(),
                                "patientId", patient.getId(), "startTime", BookingFixtures.slot(3, 10, 0).toString()))))
                .andExpect(status().isCreated());
    }

    @Test
    void acceptingAnInviteVerifiesTheAddress() throws Exception {
        String created = mvc.perform(post("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(fixtures.admin()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "firstName", "Ngozi",
                                "lastName", "Eze", "role", "PROVIDER"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.emailVerified").value(false))
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(created).get("invite").get("token").asString();
        UUID id = UUID.fromString(json.readTree(created).get("user").get("id").asString());

        mvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD))))
                .andExpect(status().isNoContent());

        assertThat(users.findById(id).orElseThrow().isEmailVerified()).isTrue();
    }

    private User signUp(String email) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD,
                                "firstName", "Ada", "lastName", "Obi"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andReturn().getResponse().getContentAsString();
        return users.findById(UUID.fromString(json.readTree(body).get("id").asString())).orElseThrow();
    }

    private ResultActions verify(String token) throws Exception {
        return mvc.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("token", token))));
    }

    private ResultActions book(User patient, Provider provider) throws Exception {
        return mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, bearer(patient))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("providerId", provider.profileId(),
                        "startTime", BookingFixtures.slot(2, 9, 0).toString()))));
    }

    private String bearer(User user) {
        return "Bearer " + accessTokens.issue(user);
    }

    private static String uniqueEmail() {
        return "verify-" + UUID.randomUUID() + "@example.com";
    }
}
