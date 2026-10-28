package com.tmdc.dialink.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3 acceptance: signup, login, token expiry, refresh rotation, reuse detection, logout. */
@AutoConfigureMockMvc
class AuthFlowTest extends IntegrationTestBase {

    private static final String PASSWORD = "correct horse battery";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    SecretKey jwtSigningKey;

    @Autowired
    JwtSettings jwtSettings;

    @Autowired
    com.tmdc.dialink.user.UserAccounts accounts;

    @Nested
    class Signup {

        @Test
        void createsPatientWithArgon2idHash() throws Exception {
            String email = uniqueEmail();
            MvcResult result = signup(email, PASSWORD)
                    .andExpect(status().isCreated())
                    .andExpect(header().string(HttpHeaders.LOCATION, startsWith("/api/v1/users/")))
                    .andExpect(jsonPath("$.email").value(email))
                    .andExpect(jsonPath("$.role").value("PATIENT"))
                    .andExpect(jsonPath("$.password").doesNotExist())
                    .andExpect(jsonPath("$.passwordHash").doesNotExist())
                    .andReturn();

            UUID id = UUID.fromString(body(result).get("id").asString());
            assertThat(id.version()).as("UUIDv7").isEqualTo(7);
            Map<String, Object> row = jdbc.queryForMap("SELECT role, password_hash FROM users WHERE id = ?", id);
            assertThat(row.get("role")).isEqualTo("PATIENT");
            assertThat((String) row.get("password_hash")).startsWith("$argon2id$").doesNotContain(PASSWORD);
        }

        @Test
        void duplicateEmailIsRejectedCaseInsensitively() throws Exception {
            String email = uniqueEmail();
            signup(email, PASSWORD).andExpect(status().isCreated());

            signup(email.toUpperCase(), PASSWORD)
                    .andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:email-already-registered"));
        }

        @Test
        void cannotChooseARole() throws Exception {
            mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "email", uniqueEmail(), "password", PASSWORD, "firstName", "Ada", "lastName", "Obi",
                                    "role", "ADMIN"))))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void passwordShorterThan12IsRejectedWithoutEchoingIt() throws Exception {
            signup(uniqueEmail(), "short-pw-1")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[0].field").value("password"))
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("short-pw-1"))));
        }
    }

    @Nested
    class Login {

        @Test
        void succeedsWithBearerAndRefreshTokens() throws Exception {
            String email = registered();
            JsonNode tokens = body(login(email, PASSWORD).andExpect(status().isOk()).andReturn());

            assertThat(tokens.get("tokenType").asString()).isEqualTo("Bearer");
            assertThat(tokens.get("expiresIn").asLong()).isEqualTo(900);
            assertThat(tokens.get("refreshExpiresIn").asLong()).isEqualTo(14 * 24 * 3600);

            mvc.perform(post("/api/v1/auth/logout-all").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                    .andExpect(status().isNoContent());
        }

        @Test
        void accessTokenCarriesTheSpecClaims() throws Exception {
            String email = registered();
            JsonNode tokens = body(login(email, PASSWORD).andReturn());
            JsonNode claims = json.readTree(Base64.getUrlDecoder()
                    .decode(tokens.get("accessToken").asString().split("\\.")[1]));

            assertThat(claims.has("sub") && claims.has("role") && claims.has("iat")
                    && claims.has("exp") && claims.has("jti")).isTrue();
            assertThat(claims.get("role").asString()).isEqualTo("PATIENT");
            assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(900);
            assertThat(claims.get("iss").asString()).isEqualTo("dialink-test");
        }

        @Test
        void unknownEmailAndWrongPasswordGetIdenticalResponses() throws Exception {
            String email = registered();
            String wrongPassword = login(email, "wrong password 123").andExpect(status().isUnauthorized())
                    .andReturn().getResponse().getContentAsString();
            String unknownEmail = login(uniqueEmail(), PASSWORD).andExpect(status().isUnauthorized())
                    .andReturn().getResponse().getContentAsString();

            assertThat(withoutRequestId(wrongPassword)).isEqualTo(withoutRequestId(unknownEmail));
        }

        @Test
        void suspendedAccountGetsTheSameGenericFailure() throws Exception {
            String email = registered();
            jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE lower(email) = ?", email);

            login(email, PASSWORD)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-credentials"));
        }

        @Test
        void softDeletedAccountCannotSignIn() throws Exception {
            String email = registered();
            jdbc.update("UPDATE users SET deleted_at = now() WHERE lower(email) = ?", email);

            login(email, PASSWORD).andExpect(status().isUnauthorized());
        }

        @Test
        void loginEmailIsCaseInsensitive() throws Exception {
            String email = registered();
            login(email.toUpperCase(), PASSWORD).andExpect(status().isOk());
        }
    }

    @Nested
    class AccessTokens {

        /** A real account: tokens are also checked against the database (AccountStillValid). */
        private UUID userId;

        @org.junit.jupiter.api.BeforeEach
        void account() {
            userId = accounts.create(new com.tmdc.dialink.user.NewAccount("tokens-" + UUID.randomUUID() + "@example.com",
                    "Token", "Test", null, com.tmdc.dialink.user.Role.PATIENT), PASSWORD).getId();
        }

        @Test
        void protectedEndpointRequiresAToken() throws Exception {
            mvc.perform(post("/api/v1/auth/logout-all"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.requestId").exists());
        }

        @Test
        void expiredTokenIsRejected() throws Exception {
            Instant past = Instant.now().minus(1, ChronoUnit.HOURS);
            String token = sign(jwtSigningKey, claims -> claims.issuedAt(past).expiresAt(past.plusSeconds(900)));
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void tokenWithinSkewIsAccepted() throws Exception {
            Instant now = Instant.now();
            String token = sign(jwtSigningKey, claims -> claims.issuedAt(now.minusSeconds(915)).expiresAt(now.minusSeconds(15)));
            callProtected(token).andExpect(status().isNoContent());
        }

        @Test
        void tokenExpiredBeyondSkewIsRejected() throws Exception {
            Instant now = Instant.now();
            String token = sign(jwtSigningKey, claims -> claims.issuedAt(now.minusSeconds(960)).expiresAt(now.minusSeconds(60)));
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void tamperedPayloadIsRejected() throws Exception {
            String token = sign(jwtSigningKey, claims -> { });
            String[] parts = token.split("\\.");
            String forged = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                            .replace("\"PATIENT\"", "\"ADMIN\"").getBytes(StandardCharsets.UTF_8));
            callProtected(parts[0] + "." + forged + "." + parts[2]).andExpect(status().isUnauthorized());
        }

        @Test
        void tokenSignedWithAnotherKeyIsRejected() throws Exception {
            byte[] otherKey = new byte[64];
            new SecureRandom().nextBytes(otherKey);
            String token = sign(new SecretKeySpec(otherKey, "HmacSHA256"), claims -> { });
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void unsignedAlgNoneTokenIsRejected() throws Exception {
            String header = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}");
            String payload = b64("{\"sub\":\"" + UUID.randomUUID() + "\",\"role\":\"ADMIN\",\"iss\":\""
                    + jwtSettings.issuer() + "\",\"aud\":\"dialink-api\",\"iat\":" + Instant.now().getEpochSecond()
                    + ",\"exp\":" + Instant.now().plusSeconds(600).getEpochSecond() + ",\"jti\":\"x\"}");
            callProtected(header + "." + payload + ".").andExpect(status().isUnauthorized());
        }

        @Test
        void tokenFromAnotherEnvironmentIsRejected() throws Exception {
            String token = sign(jwtSigningKey, claims -> claims.issuer("dialink-dev"));
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void tokenForAnotherAudienceIsRejected() throws Exception {
            String token = sign(jwtSigningKey, claims -> claims.audience(List.of("some-other-api")));
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void tokenMissingRoleClaimIsRejected() throws Exception {
            String token = sign(jwtSigningKey, claims -> claims.claims(c -> c.remove("role")));
            callProtected(token).andExpect(status().isUnauthorized());
        }

        @Test
        void tokenWithAnOldVersionOrForAnUnknownUserIsRejected() throws Exception {
            String stale = sign(jwtSigningKey, claims -> claims.claim(JwtSettings.TOKEN_VERSION_CLAIM, -1));
            callProtected(stale).andExpect(status().isUnauthorized());
            String missing = sign(jwtSigningKey, claims -> claims.claims(c -> c.remove(JwtSettings.TOKEN_VERSION_CLAIM)));
            callProtected(missing).andExpect(status().isUnauthorized());
            String stranger = sign(jwtSigningKey, claims -> claims.subject(UUID.randomUUID().toString()));
            callProtected(stranger).andExpect(status().isUnauthorized());
        }

        private ResultActions callProtected(String token) throws Exception {
            return mvc.perform(post("/api/v1/auth/logout-all").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
        }

        private String sign(SecretKey key, Consumer<JwtClaimsSet.Builder> customize) {
            Instant now = Instant.now();
            JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                    .issuer(jwtSettings.issuer())
                    .audience(List.of(JwtSettings.AUDIENCE))
                    .subject(userId.toString())
                    .claim("role", "PATIENT")
                    .claim(JwtSettings.TOKEN_VERSION_CLAIM,
                            jdbc.queryForObject("SELECT token_version FROM users WHERE id = ?", Integer.class, userId))
                    .issuedAt(now)
                    .expiresAt(now.plusSeconds(900))
                    .id(UUID.randomUUID().toString());
            customize.accept(claims);
            return new NimbusJwtEncoder(new ImmutableSecret<>(key))
                    .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                    .getTokenValue();
        }
    }

    @Nested
    class RefreshTokens {

        @Test
        void onlyTheHashIsStored() throws Exception {
            String email = registered();
            String refresh = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();

            assertThat(Base64.getUrlDecoder().decode(refresh)).hasSize(32);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?",
                    Integer.class, RefreshTokenService.hash(refresh))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?",
                    Integer.class, refresh)).isZero();
        }

        @Test
        void rotationRevokesTheOldTokenAndLinksTheNewOne() throws Exception {
            String email = registered();
            String first = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();

            JsonNode rotated = body(refresh(first).andExpect(status().isOk()).andReturn());
            String second = rotated.get("refreshToken").asString();
            assertThat(second).isNotEqualTo(first);
            assertThat(rotated.get("accessToken").asString()).isNotBlank();

            Map<String, Object> old = jdbc.queryForMap(
                    "SELECT revoked, replaced_by FROM refresh_tokens WHERE token_hash = ?", RefreshTokenService.hash(first));
            UUID newId = jdbc.queryForObject("SELECT id FROM refresh_tokens WHERE token_hash = ?",
                    UUID.class, RefreshTokenService.hash(second));
            assertThat(old.get("revoked")).isEqualTo(true);
            assertThat(old.get("replaced_by")).isEqualTo(newId);

            refresh(second).andExpect(status().isOk());
        }

        @Test
        void reusingARotatedTokenRevokesEverySession() throws Exception {
            String email = registered();
            String first = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();
            String otherDevice = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();
            String second = body(refresh(first).andReturn()).get("refreshToken").asString();

            refresh(first)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-refresh-token"));

            // The legitimate successor and the other device's session are now dead too.
            refresh(second).andExpect(status().isUnauthorized());
            refresh(otherDevice).andExpect(status().isUnauthorized());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens t JOIN users u ON u.id = t.user_id "
                    + "WHERE lower(u.email) = ? AND NOT t.revoked", Integer.class, email)).isZero();
        }

        @Test
        void expiredRefreshTokenIsRejected() throws Exception {
            String email = registered();
            String refresh = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();
            jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                    RefreshTokenService.hash(refresh));

            refresh(refresh).andExpect(status().isUnauthorized());
        }

        @Test
        void unknownRefreshTokenIsRejected() throws Exception {
            refresh("not-a-real-token").andExpect(status().isUnauthorized());
        }

        @Test
        void refreshFailsOnceTheAccountIsSuspended() throws Exception {
            String email = registered();
            String refresh = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();
            jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE lower(email) = ?", email);

            refresh(refresh).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    class Logout {

        @Test
        void logoutRevokesTheGivenRefreshToken() throws Exception {
            String email = registered();
            String refresh = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();

            logout(refresh).andExpect(status().isNoContent());
            refresh(refresh).andExpect(status().isUnauthorized());
        }

        @Test
        void logoutIsIdempotentAndRevealsNothing() throws Exception {
            logout("not-a-real-token").andExpect(status().isNoContent());
        }

        @Test
        void logoutAllRevokesEverySessionOfTheCaller() throws Exception {
            String email = registered();
            JsonNode deviceA = body(login(email, PASSWORD).andReturn());
            String deviceB = body(login(email, PASSWORD).andReturn()).get("refreshToken").asString();
            String otherUser = body(login(registered(), PASSWORD).andReturn()).get("refreshToken").asString();

            mvc.perform(post("/api/v1/auth/logout-all").header(HttpHeaders.AUTHORIZATION, bearer(deviceA)))
                    .andExpect(status().isNoContent());

            refresh(deviceA.get("refreshToken").asString()).andExpect(status().isUnauthorized());
            refresh(deviceB).andExpect(status().isUnauthorized());
            refresh(otherUser).andExpect(status().isOk());
        }

        private ResultActions logout(String refreshToken) throws Exception {
            return mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("refreshToken", refreshToken))));
        }
    }

    @Test
    void otherRoutesStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized());
    }

    // --- helpers --------------------------------------------------------------------------

    private String registered() throws Exception {
        String email = uniqueEmail();
        signup(email, PASSWORD).andExpect(status().isCreated());
        return email;
    }

    private ResultActions signup(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password,
                        "firstName", "Ada", "lastName", "Obi"))));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.USER_AGENT, "AuthFlowTest")
                .content(json.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("refreshToken", refreshToken))));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private static String bearer(JsonNode tokens) {
        return "Bearer " + tokens.get("accessToken").asString();
    }

    private String withoutRequestId(String problemJson) {
        JsonNode node = json.readTree(problemJson);
        ((tools.jackson.databind.node.ObjectNode) node).remove("requestId");
        return node.toString();
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }
}
