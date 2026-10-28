package com.tmdc.dialink.mfa;

import com.tmdc.dialink.auth.RefreshCookie;
import com.tmdc.dialink.support.BookingFixtures;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec 6 / OPEN_QUESTIONS #16: TOTP MFA, required for providers and admins. */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class MfaFlowTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    BookingFixtures fixtures;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    private User provider;

    @BeforeEach
    void provider() {
        provider = fixtures.account(Role.PROVIDER);
    }

    @Nested
    class Enrolment {

        @Test
        void firstSignInSetsUpAnAuthenticatorBeforeAnyToken() throws Exception {
            JsonNode challenge = login(provider).andExpect(status().isOk())
                    .andExpect(jsonPath("$.mfaRequired").value("ENROLL"))
                    .andExpect(jsonPath("$.accessToken").doesNotExist())
                    .andExpect(jsonPath("$.refreshToken").doesNotExist())
                    .andExpect(jsonPath("$.expiresIn").value(600))
                    .andReturn().getResponse().getContentAsString().transform(MfaFlowTest.this::read);
            String mfaToken = challenge.get("mfaToken").asString();

            JsonNode enrollment = read(post("/api/v1/auth/mfa/enroll", Map.of("mfaToken", mfaToken))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            String secret = enrollment.get("secret").asString();
            assertThat(secret).matches("[A-Z2-7]{32}");
            assertThat(enrollment.get("otpauthUri").asString())
                    .startsWith("otpauth://totp/Dialink%3A" + provider.getEmail().replace("@", "%40"))
                    .contains("secret=" + secret, "issuer=Dialink", "digits=6", "period=30");

            post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", wrongCode(secret)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-mfa-code"));
            JsonNode tokens = read(post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNow(secret)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken").exists())
                    .andExpect(jsonPath("$.refreshToken").exists())
                    .andReturn().getResponse().getContentAsString());
            assertThat(tokens.get("recoveryCodes")).hasSize(10);
            assertThat(tokens.get("recoveryCodes").get(0).asString()).matches("[A-Z2-7]{4}(-[A-Z2-7]{4}){3}");

            assertThat(jdbc.queryForObject("SELECT mfa_enabled FROM users WHERE id = ?", Boolean.class, provider.getId())).isTrue();
            // The challenge is single use.
            post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNextStep(secret)))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:mfa-challenge-expired"));
        }

        @Test
        void theSecretIsEncryptedAndRecoveryCodesAreOnlyHashed() throws Exception {
            Enrolled enrolled = enrol(provider);

            byte[] stored = jdbc.queryForObject("SELECT secret FROM mfa_credentials WHERE user_id = ?", byte[].class, provider.getId());
            assertThat(stored[0]).as("key version").isEqualTo((byte) 1);
            assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain(enrolled.secret());
            List<String> hashes = jdbc.queryForList("SELECT code_hash FROM mfa_recovery_codes WHERE user_id = ?", String.class, provider.getId());
            assertThat(hashes).hasSize(10).allMatch(h -> h.matches("[0-9a-f]{64}"));
            assertThat(hashes).doesNotContain(enrolled.recoveryCodes().toArray(String[]::new));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_challenges WHERE token_hash = ?", Integer.class,
                    enrolled.lastMfaToken())).as("challenge token stored hashed only").isZero();
        }

        @Test
        void restartingEnrolmentReplacesAnUnconfirmedSecret() throws Exception {
            String mfaToken = mfaToken(login(provider));
            String first = enroll(mfaToken);
            String second = enroll(mfaToken);
            assertThat(second).isNotEqualTo(first);

            post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNow(first)))
                    .andExpect(status().isUnauthorized());
            post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNow(second)))
                    .andExpect(status().isOk());
        }

        @Test
        void adminsMustEnrolTooButPatientsSignInDirectly() throws Exception {
            login(fixtures.account(Role.ADMIN)).andExpect(jsonPath("$.mfaRequired").value("ENROLL"));
            login(fixtures.account(Role.PATIENT))
                    .andExpect(jsonPath("$.accessToken").exists())
                    .andExpect(jsonPath("$.mfaRequired").doesNotExist());
        }
    }

    @Nested
    class SigningIn {

        private Enrolled enrolled;

        @BeforeEach
        void enrolled() throws Exception {
            enrolled = enrol(provider);
        }

        @Test
        void laterSignInsAskForTheCodeAndACodeWorksOnlyOnce() throws Exception {
            String mfaToken = mfaToken(login(provider).andExpect(jsonPath("$.mfaRequired").value("VERIFY")));
            // The code that confirmed enrolment was just used: it cannot sign in again.
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", enrolled.usedCode()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-mfa-code"));
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNextStep(enrolled.secret())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessToken").exists())
                    .andExpect(jsonPath("$.recoveryCodes").doesNotExist());
        }

        @Test
        void aRecoveryCodeWorksOnceInAnyFormatting() throws Exception {
            String code = enrolled.recoveryCodes().getFirst();
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken(login(provider)), "recoveryCode", code.toLowerCase().replace("-", " ")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.recoveryCodesRemaining").value(9));
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken(login(provider)), "recoveryCode", code))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void fiveWrongCodesEndTheChallenge() throws Exception {
            String mfaToken = mfaToken(login(provider));
            for (int i = 0; i < MfaChallenge.MAX_ATTEMPTS; i++) {
                post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", wrongCode(enrolled.secret())))
                        .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-mfa-code"));
            }
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNextStep(enrolled.secret())))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:mfa-challenge-expired"));
        }

        @Test
        void expiredSupersededAndWrongPurposeChallengesAreRefused() throws Exception {
            String expired = mfaToken(login(provider));
            jdbc.update("UPDATE mfa_challenges SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                    com.tmdc.dialink.common.OpaqueTokens.hash(expired));
            verify(expired).andExpect(jsonPath("$.type").value("urn:dialink:problem:mfa-challenge-expired"));

            String superseded = mfaToken(login(provider));
            String current = mfaToken(login(provider));
            verify(superseded).andExpect(status().isUnauthorized());
            post("/api/v1/auth/mfa/enroll", Map.of("mfaToken", current)).andExpect(status().isUnauthorized());
            verify(current).andExpect(status().isOk());
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", "not-a-real-token", "code", "123456")).andExpect(status().isUnauthorized());
        }

        @Test
        void exactlyOneFactorMustBeGiven() throws Exception {
            String mfaToken = mfaToken(login(provider));
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken)).andExpect(status().isBadRequest());
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", "123456", "recoveryCode", "AAAA-BBBB-CCCC-DDDD"))
                    .andExpect(status().isBadRequest());
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", "12345")).andExpect(status().isBadRequest());
        }

        @Test
        void webClientsGetTheRefreshCookieAfterMfa() throws Exception {
            String mfaToken = mfaToken(login(provider));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/mfa/verify")
                            .header(RefreshCookie.CLIENT_HEADER, "web").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNextStep(enrolled.secret())))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.refreshToken").doesNotExist())
                    .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.startsWith(RefreshCookie.NAME + "=")));
        }

        @Test
        void recoveryCodesCanBeReplacedWithACurrentCode() throws Exception {
            String bearer = "Bearer " + enrolled.accessToken();
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/mfa/recovery-codes")
                            .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"" + wrongCode(enrolled.secret()) + "\"}"))
                    .andExpect(status().isUnauthorized());
            JsonNode fresh = read(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/mfa/recovery-codes")
                            .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\":\"" + MfaTestSupport.codeNextStep(enrolled.secret()) + "\"}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(fresh.get("recoveryCodes")).hasSize(10);

            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken(login(provider)), "recoveryCode", enrolled.recoveryCodes().getFirst()))
                    .andExpect(status().isUnauthorized());
            post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken(login(provider)), "recoveryCode", fresh.get("recoveryCodes").get(0).asString()))
                    .andExpect(status().isOk());
        }

        private ResultActions verify(String mfaToken) throws Exception {
            return post("/api/v1/auth/mfa/verify", Map.of("mfaToken", mfaToken, "code", MfaTestSupport.codeNextStep(enrolled.secret())));
        }
    }

    @Nested
    class AdminReset {

        @Test
        void anAdminResetEndsSessionsAndTheUserEnrolsAgain() throws Exception {
            Enrolled enrolled = enrol(provider);
            User admin = fixtures.admin();

            reset(admin, provider).andExpect(status().isNoContent());

            assertThat(jdbc.queryForObject("SELECT mfa_enabled FROM users WHERE id = ?", Boolean.class, provider.getId())).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_credentials WHERE user_id = ?", Integer.class, provider.getId())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_recovery_codes WHERE user_id = ?", Integer.class, provider.getId())).isZero();
            post("/api/v1/auth/refresh", Map.of("refreshToken", enrolled.refreshToken())).andExpect(status().isUnauthorized());
            login(provider).andExpect(jsonPath("$.mfaRequired").value("ENROLL"));
        }

        @Test
        void onlyAdminsResetAndNeverTheirOwn() throws Exception {
            User admin = fixtures.admin();
            reset(admin, admin).andExpect(status().isForbidden());
            reset(provider, provider).andExpect(status().isForbidden());
            reset(admin, fixtures.account(Role.PATIENT)).andExpect(status().isNotFound());
        }

        private ResultActions reset(User caller, User target) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post("/api/v1/users/{id}/mfa/reset", target.getId())
                    .header(HttpHeaders.AUTHORIZATION, fixtures.bearer(caller)));
        }
    }

    // --- helpers -------------------------------------------------------------------------

    record Enrolled(String secret, String usedCode, List<String> recoveryCodes, String accessToken, String refreshToken,
                    String lastMfaToken) {
    }

    private Enrolled enrol(User user) throws Exception {
        String mfaToken = mfaToken(login(user));
        String secret = enroll(mfaToken);
        String code = MfaTestSupport.codeNow(secret);
        JsonNode tokens = read(post("/api/v1/auth/mfa/confirm", Map.of("mfaToken", mfaToken, "code", code))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<String> codes = new ArrayList<>();
        tokens.get("recoveryCodes").forEach(c -> codes.add(c.asString()));
        return new Enrolled(secret, code, codes, tokens.get("accessToken").asString(), tokens.get("refreshToken").asString(), mfaToken);
    }

    private String enroll(String mfaToken) throws Exception {
        return read(post("/api/v1/auth/mfa/enroll", Map.of("mfaToken", mfaToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("secret").asString();
    }

    private ResultActions login(User user) throws Exception {
        return post("/api/v1/auth/login", Map.of("email", user.getEmail(), "password", BookingFixtures.PASSWORD));
    }

    private String mfaToken(ResultActions login) throws Exception {
        return read(login.andReturn().getResponse().getContentAsString()).get("mfaToken").asString();
    }

    private ResultActions post(String path, Map<String, ?> body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode read(String body) {
        return json.readTree(body);
    }

    /** A six-digit code that is not valid for this secret in the current drift window. */
    private static String wrongCode(String secret) {
        java.util.Set<String> valid = new java.util.HashSet<>();
        java.time.Instant now = java.time.Instant.now();
        for (int drift = -2; drift <= 2; drift++) {
            valid.add(Totp.code(secret, now.plusSeconds(30L * drift)));
        }
        for (int i = 0; ; i++) {
            String candidate = String.format("%06d", i);
            if (!valid.contains(candidate)) {
                return candidate;
            }
        }
    }
}
