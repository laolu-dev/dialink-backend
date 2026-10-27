package com.tmdc.dialink.user;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** OPEN_QUESTIONS #14: admins invite; the person chooses their own password. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "dialink.web.base-url=https://admin.example.test/")
class InviteFlowTest extends IntegrationTestBase {

    private static final String PASSWORD = "invite test password";

    @Autowired
    MockMvc mvc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    AccessTokenService accessTokens;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    private User admin;

    @BeforeEach
    void createAdmin() {
        admin = accounts.create(new NewAccount(uniqueEmail(), "Ada", "Admin", null, Role.ADMIN), PASSWORD);
    }

    @Test
    void linkPointsAtTheWebAppWithTheTokenInTheFragmentAndOnlyItsHashIsStored() throws Exception {
        JsonNode created = invite(Role.PROVIDER);
        String url = created.get("invite").get("acceptUrl").asString();

        assertThat(url).startsWith("https://admin.example.test/accept-invite#token=");
        assertThat(created.get("invite").has("token")).as("token only via the link").isFalse();
        String token = url.substring(url.indexOf("#token=") + 7);
        UUID userId = UUID.fromString(created.get("user").get("id").asString());
        assertThat(jdbc.queryForObject("SELECT token_hash FROM account_invites WHERE user_id = ?", String.class, userId))
                .isEqualTo(OpaqueTokens.hash(token)).isNotEqualTo(token);
        assertThat(jdbc.queryForObject("SELECT password_hash IS NULL FROM users WHERE id = ?", Boolean.class, userId))
                .isTrue();
    }

    @Test
    void anInviteWorksOnce() throws Exception {
        String token = tokenOf(invite(Role.PROVIDER));

        accept(token, PASSWORD).andExpect(status().isNoContent());
        accept(token, "another long password")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-invite"));
    }

    @Test
    void anExpiredInviteIsRejectedLikeAnUnknownOne() throws Exception {
        String token = tokenOf(invite(Role.ADMIN));
        jdbc.update("UPDATE account_invites SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                OpaqueTokens.hash(token));

        String expired = accept(token, PASSWORD).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        String unknown = accept(OpaqueTokens.newToken(), PASSWORD).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(expired).get("detail")).isEqualTo(json.readTree(unknown).get("detail"));
    }

    @Test
    void reissuingRevokesThePreviousLink() throws Exception {
        JsonNode created = invite(Role.PROVIDER);
        String first = tokenOf(created);
        String userId = created.get("user").get("id").asString();

        String reissued = asAdmin(post("/api/v1/users/{id}/invite", userId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String second = tokenOf(json.readTree(reissued).get("acceptUrl").asString());

        accept(first, PASSWORD).andExpect(status().isBadRequest());
        accept(second, PASSWORD).andExpect(status().isNoContent());
        // Once accepted, there is nothing to re-issue.
        asAdmin(post("/api/v1/users/{id}/invite", userId)).andExpect(status().isConflict());
    }

    @Test
    void theChosenPasswordMustMeetThePolicyAndIsNeverEchoed() throws Exception {
        String token = tokenOf(invite(Role.PROVIDER));

        accept(token, "short-pw-1")
                .andExpect(status().isBadRequest())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("short-pw-1", token));
        accept(token, PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void anInvitedProviderIsNotInTheDirectoryUntilTheyAccept() throws Exception {
        JsonNode created = invite(Role.PROVIDER);
        String userId = created.get("user").get("id").asString();
        String profile = asAdmin(post("/api/v1/providers").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("userId", userId, "specialty", "Cardiology",
                                "licenseNumber", "LIC-" + UUID.randomUUID(), "timeZone", "Africa/Lagos"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String providerId = json.readTree(profile).get("id").asString();
        User patient = accounts.create(new NewAccount(uniqueEmail(), "Pat", "Ient", null, Role.PATIENT), PASSWORD);

        mvc.perform(get("/api/v1/providers/{id}", providerId).header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isNotFound());
        accept(tokenOf(created), PASSWORD).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/providers/{id}", providerId).header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Ngozi"))
                .andExpect(jsonPath("$.lastName").value("Eze"));
    }

    @Test
    void usersEditTheirOwnNameButNotSomeoneElses() throws Exception {
        User patient = accounts.create(new NewAccount(uniqueEmail(), "Pat", "Ient", null, Role.PATIENT), PASSWORD);
        User other = accounts.create(new NewAccount(uniqueEmail(), "Oth", "Er", null, Role.PATIENT), PASSWORD);

        mvc.perform(patch("/api/v1/users/{id}", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"  Patricia \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Patricia"))
                .andExpect(jsonPath("$.lastName").value("Ient"));
        mvc.perform(patch("/api/v1/users/{id}", other.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"Mallory\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/users/{id}", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\":\"   \"}"))
                .andExpect(status().isBadRequest());
        // Role and email are not editable here.
        mvc.perform(patch("/api/v1/users/{id}", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void signupRequiresNames() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "password", PASSWORD))))
                .andExpect(status().isBadRequest());
    }

    // --- helpers -------------------------------------------------------------------------

    private JsonNode invite(Role role) throws Exception {
        String body = asAdmin(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "firstName", "Ngozi",
                                "lastName", "Eze", "role", role.name()))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private static String tokenOf(JsonNode created) {
        return tokenOf(created.get("invite").get("acceptUrl").asString());
    }

    private static String tokenOf(String url) {
        return url.substring(url.indexOf("#token=") + 7);
    }

    private ResultActions accept(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("token", token, "password", password))));
    }

    private ResultActions asAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(admin)));
    }

    private String bearer(User user) {
        return "Bearer " + accessTokens.issue(user);
    }

    private static String uniqueEmail() {
        return "invite-" + UUID.randomUUID() + "@example.com";
    }
}
