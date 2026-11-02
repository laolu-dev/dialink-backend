package com.tmdc.dialink.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.support.SentEmails;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Patients sign in with Google; ID tokens are signed here with a local key standing in for Google's. */
@AutoConfigureMockMvc
@Import({BookingFixtures.class, SentEmails.class, GoogleSignInTest.LocalGoogleKeys.class})
@TestPropertySource(properties = "dialink.google.client-ids=" + GoogleSignInTest.CLIENT_ID + ",other-platform-client")
class GoogleSignInTest extends IntegrationTestBase {

    static final String CLIENT_ID = "test-android-client.apps.googleusercontent.com";
    private static final RSAKey GOOGLE_KEY = rsaKey();
    private static final RSAKey OTHER_KEY = rsaKey();

    @TestConfiguration
    static class LocalGoogleKeys {
        @Bean
        @Primary
        GoogleIdTokens localGoogleIdTokens(GoogleProperties properties) throws JOSEException {
            return new GoogleIdTokens(properties, NimbusJwtDecoder.withPublicKey(GOOGLE_KEY.toRSAPublicKey()).build());
        }
    }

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

    @Test
    void aNewAddressGetsAPatientAccountWithAConfirmedAddressAndNoPassword() throws Exception {
        String email = "Ada." + UUID.randomUUID() + "@Gmail.com";
        String subject = subject();

        String body = google(token(claims(subject, email))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        Map<String, Object> user = jdbc.queryForMap("SELECT id, role, status, password_hash, email_verified_at, first_name, "
                + "last_name FROM users WHERE email = ?", email.toLowerCase());
        assertThat(user.get("role")).isEqualTo("PATIENT");
        assertThat(user.get("status")).isEqualTo("ACTIVE");
        assertThat(user.get("password_hash")).isNull();
        assertThat(user.get("email_verified_at")).isNotNull();
        assertThat(user.get("first_name")).isEqualTo("Ada");
        assertThat(user.get("last_name")).isEqualTo("Obi");

        String accessToken = json.readTree(body).get("accessToken").asString();
        mvc.perform(get("/api/v1/users/{id}", user.get("id")).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());

        // The same Google account signs in to the same Dialink account, even after changing its email.
        Map<String, Object> changedEmail = claims(subject, "renamed-" + UUID.randomUUID() + "@gmail.com");
        google(token(changedEmail)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities WHERE user_id = ?", Integer.class,
                user.get("id"))).isEqualTo(1);
        // No password, so password sign-in never works for this account.
        login(email, "").andExpect(status().isBadRequest());
        login(email, "any password at all").andExpect(status().isUnauthorized());
    }

    @Test
    void anExistingPatientIsLinkedAndTheirAddressConfirmed() throws Exception {
        String email = "linked-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", BookingFixtures.PASSWORD,
                                "firstName", "Chidi", "lastName", "Okafor"))))
                .andExpect(status().isCreated());

        google(token(claims(subject(), email.toUpperCase()))).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE email = ?", Boolean.class, email))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT first_name FROM users WHERE email = ?", String.class, email)).isEqualTo("Chidi");
        login(email, BookingFixtures.PASSWORD).andExpect(status().isOk());
    }

    @Test
    void providersAndAdminsCannotUseGoogle() throws Exception {
        for (User staff : List.of(fixtures.account(Role.PROVIDER), fixtures.admin())) {
            google(token(claims(subject(), staff.getEmail()))).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:google-sign-in-patients-only"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities i JOIN users u ON u.id = i.user_id "
                + "WHERE u.role <> 'PATIENT'", Integer.class)).isZero();
    }

    @Test
    void anAddressGoogleHasNotVerifiedIsNotTrusted() throws Exception {
        User patient = fixtures.account(Role.PATIENT);
        Map<String, Object> claims = claims(subject(), patient.getEmail());
        claims.put("email_verified", false);

        google(token(claims)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:google-email-not-verified"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities WHERE user_id = ?", Integer.class,
                patient.getId())).isZero();
    }

    @Test
    void tokensNotFromGoogleOrNotForUsAreRefused() throws Exception {
        String email = "refused-" + UUID.randomUUID() + "@gmail.com";
        Map<String, Object> otherAudience = claims(subject(), email);
        otherAudience.put("aud", "someone-elses-app.apps.googleusercontent.com");
        Map<String, Object> otherIssuer = claims(subject(), email);
        otherIssuer.put("iss", "https://evil.example.com");
        Map<String, Object> expired = claims(subject(), email);
        expired.put("exp", Date.from(Instant.now().minus(2, ChronoUnit.HOURS)));

        for (String token : List.of(token(otherAudience), token(otherIssuer), token(expired),
                token(claims(subject(), email), OTHER_KEY), "not-a-jwt")) {
            google(token).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-google-token"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
    }

    @Test
    void anyConfiguredClientIdIsAccepted() throws Exception {
        Map<String, Object> claims = claims(subject(), "ios-" + UUID.randomUUID() + "@gmail.com");
        claims.put("aud", "other-platform-client");
        google(token(claims)).andExpect(status().isCreated());
    }

    @Test
    void aSuspendedPatientCannotSignInWithGoogle() throws Exception {
        String subject = subject();
        String email = "suspended-" + UUID.randomUUID() + "@gmail.com";
        google(token(claims(subject, email))).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE email = ?", email);

        google(token(claims(subject, email))).andExpect(status().isUnauthorized());
    }

    @Test
    void anAccountLinkedToOneGoogleAccountRefusesAnother() throws Exception {
        String email = "one-google-" + UUID.randomUUID() + "@gmail.com";
        google(token(claims(subject(), email))).andExpect(status().isCreated());

        google(token(claims(subject(), email))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:google-account-conflict"));
    }

    @Test
    void aPatientWithAPasswordCanUnlinkGoogle() throws Exception {
        String email = "unlink-" + UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", BookingFixtures.PASSWORD,
                                "firstName", "Ngozi", "lastName", "Eze"))))
                .andExpect(status().isCreated());
        String subject = subject();
        String token = accessToken(google(token(claims(subject, email))).andExpect(status().isOk()));
        UUID id = userId(email);
        self(id, token).andExpect(jsonPath("$.googleLinked").value(true)).andExpect(jsonPath("$.passwordSet").value(true));

        mvc.perform(delete("/api/v1/auth/google").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        self(id, token).andExpect(jsonPath("$.googleLinked").value(false));
        assertThat(emails.last(email).subject()).isEqualTo("Google sign-in was removed from your Dialink account");
        mvc.perform(delete("/api/v1/auth/google").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:google-not-linked"));
        login(email, BookingFixtures.PASSWORD).andExpect(status().isOk());
        // The same Google account links again at its next sign-in, through the matching address.
        google(token(claims(subject, email))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities WHERE user_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void anAccountWithoutAPasswordCannotUnlinkGoogle() throws Exception {
        String email = "google-only-" + UUID.randomUUID() + "@gmail.com";
        String token = accessToken(google(token(claims(subject(), email))).andExpect(status().isCreated()));
        UUID id = userId(email);
        self(id, token).andExpect(jsonPath("$.passwordSet").value(false)).andExpect(jsonPath("$.googleLinked").value(true));

        mvc.perform(delete("/api/v1/auth/google").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:password-required"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities WHERE user_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    private ResultActions self(UUID id, String token) throws Exception {
        return mvc.perform(get("/api/v1/users/{id}", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }

    private String accessToken(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("accessToken").asString();
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email.toLowerCase());
    }

    private ResultActions google(String idToken) throws Exception {
        return mvc.perform(post("/api/v1/auth/google").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("idToken", idToken))));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private static Map<String, Object> claims(String subject, String email) {
        Instant now = Instant.now();
        Map<String, Object> claims = new HashMap<>();
        claims.put("iss", "https://accounts.google.com");
        claims.put("aud", CLIENT_ID);
        claims.put("sub", subject);
        claims.put("email", email);
        claims.put("email_verified", true);
        claims.put("given_name", "Ada");
        claims.put("family_name", "Obi");
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plus(1, ChronoUnit.HOURS)));
        return claims;
    }

    private static String token(Map<String, Object> claims) throws JOSEException {
        return token(claims, GOOGLE_KEY);
    }

    private static String token(Map<String, Object> claims, RSAKey key) throws JOSEException {
        JWTClaimsSet.Builder set = new JWTClaimsSet.Builder();
        claims.forEach(set::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), set.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static String subject() {
        return String.valueOf(Math.abs(UUID.randomUUID().getMostSignificantBits()));
    }

    private static RSAKey rsaKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
