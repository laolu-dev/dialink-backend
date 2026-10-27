package com.tmdc.dialink.security;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.patient.PatientDtos.PatientProfileRequest;
import com.tmdc.dialink.patient.PatientProfileService;
import com.tmdc.dialink.provider.ProviderDtos.CreateProviderRequest;
import com.tmdc.dialink.provider.ProviderDtos.ProviderResponse;
import com.tmdc.dialink.provider.ProviderService;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 4/5 acceptance: every role against every endpoint that exists so far (spec 7), and
 * IDOR attempts. Appointment rows are added with the appointment endpoints in Phase 6.
 */
@AutoConfigureMockMvc
class AuthorizationMatrixTest extends IntegrationTestBase {

    private static final String PASSWORD = "matrix test password";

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

    @Autowired
    ProviderService providerService;

    @Autowired
    PatientProfileService patientProfiles;

    /** Caller under test; ANONYMOUS sends no token. */
    enum Caller { ANONYMOUS, PATIENT, PROVIDER, ADMIN }

    enum Endpoint {
        LIST_USERS, GET_SELF, GET_OTHER_PATIENT, CREATE_USER, LOGOUT_ALL, SIGNUP,
        PUT_PATIENT_PROFILE, GET_OTHER_PATIENT_PROFILE,
        LIST_PROVIDERS, GET_PROVIDER, CREATE_PROVIDER_PROFILE, UPDATE_PROVIDER_PROFILE,
        LIST_SCHEDULES, ADD_SCHEDULE_TO_OWN_PROFILE
    }

    private Map<Caller, User> users;
    private User otherPatient;
    /** Profile of the PROVIDER caller. */
    private ProviderResponse providerProfile;

    @BeforeEach
    void createCallers() {
        users = Map.of(
                Caller.PATIENT, account(Role.PATIENT),
                Caller.PROVIDER, account(Role.PROVIDER),
                Caller.ADMIN, account(Role.ADMIN));
        otherPatient = account(Role.PATIENT);
        providerProfile = providerProfileFor(users.get(Caller.PROVIDER));
        patientProfiles.put(new CurrentUser(otherPatient.getId(), Role.PATIENT), otherPatient.getId(),
                new PatientProfileRequest(null, "female", null, null));
    }

    static Stream<Arguments> matrix() {
        return Stream.of(
                //            endpoint                    anonymous patient provider admin
                row(Endpoint.LIST_USERS,                   401,      403,    403,     200),
                row(Endpoint.GET_SELF,                     401,      200,    200,     200),
                row(Endpoint.GET_OTHER_PATIENT,            401,      404,    404,     200),
                row(Endpoint.CREATE_USER,                  401,      403,    403,     201),
                row(Endpoint.LOGOUT_ALL,                   401,      204,    204,     204),
                row(Endpoint.SIGNUP,                       201,      201,    201,     201),
                // patient profile of the PATIENT caller (admin acts on it too); providers have no access yet
                row(Endpoint.PUT_PATIENT_PROFILE,          401,      201,    403,     201),
                row(Endpoint.GET_OTHER_PATIENT_PROFILE,    401,      404,    403,     200),
                row(Endpoint.LIST_PROVIDERS,               401,      200,    200,     200),
                row(Endpoint.GET_PROVIDER,                 401,      200,    200,     200),
                row(Endpoint.CREATE_PROVIDER_PROFILE,      401,      403,    403,     201),
                row(Endpoint.UPDATE_PROVIDER_PROFILE,      401,      403,    403,     200),
                row(Endpoint.LIST_SCHEDULES,               401,      200,    200,     200),
                // schedule of the PROVIDER caller's own profile
                row(Endpoint.ADD_SCHEDULE_TO_OWN_PROFILE,  401,      403,    201,     201)
        ).flatMap(s -> s);
    }

    private static Stream<Arguments> row(Endpoint endpoint, int anonymous, int patient, int provider, int admin) {
        return Stream.of(
                Arguments.of(endpoint, Caller.ANONYMOUS, anonymous),
                Arguments.of(endpoint, Caller.PATIENT, patient),
                Arguments.of(endpoint, Caller.PROVIDER, provider),
                Arguments.of(endpoint, Caller.ADMIN, admin));
    }

    @ParameterizedTest(name = "{1} {0} -> {2}")
    @MethodSource("matrix")
    void roleMatrix(Endpoint endpoint, Caller caller, int expectedStatus) throws Exception {
        MockHttpServletRequestBuilder request = switch (endpoint) {
            case LIST_USERS -> get("/api/v1/users");
            case GET_SELF -> get("/api/v1/users/{id}",
                    caller == Caller.ANONYMOUS ? otherPatient.getId() : users.get(caller).getId());
            case GET_OTHER_PATIENT -> get("/api/v1/users/{id}", otherPatient.getId());
            case CREATE_USER -> post("/api/v1/users").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of(
                            "email", uniqueEmail(), "firstName", "Ngozi", "lastName", "Eze", "role", "PROVIDER")));
            case LOGOUT_ALL -> post("/api/v1/auth/logout-all");
            case SIGNUP -> post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "password", PASSWORD,
                            "firstName", "Ada", "lastName", "Obi")));
            case PUT_PATIENT_PROFILE -> put("/api/v1/users/{id}/patient-profile", users.get(Caller.PATIENT).getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("dateOfBirth", "1990-04-17", "address", "1 Test Street")));
            case GET_OTHER_PATIENT_PROFILE -> get("/api/v1/users/{id}/patient-profile", otherPatient.getId());
            case LIST_PROVIDERS -> get("/api/v1/providers");
            case GET_PROVIDER -> get("/api/v1/providers/{id}", providerProfile.id());
            case CREATE_PROVIDER_PROFILE -> post("/api/v1/providers").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(providerBody(account(Role.PROVIDER).getId())));
            case UPDATE_PROVIDER_PROFILE -> put("/api/v1/providers/{id}", providerProfile.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("specialty", "Cardiology",
                            "licenseNumber", "LIC-" + UUID.randomUUID(), "timeZone", "Africa/Lagos")));
            case LIST_SCHEDULES -> get("/api/v1/providers/{id}/schedules", providerProfile.id());
            case ADD_SCHEDULE_TO_OWN_PROFILE -> post("/api/v1/providers/{id}/schedules", providerProfile.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("dayOfWeek", "MONDAY", "startTime", "09:00",
                            "endTime", "12:00", "slotMinutes", 30)));
        };
        if (caller != Caller.ANONYMOUS) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokens.issue(users.get(caller)));
        }
        mvc.perform(request).andExpect(status().is(expectedStatus));
    }

    @Nested
    class Idor {

        @Test
        void anotherUsersIdLooksExactlyLikeAnUnknownId() throws Exception {
            String token = bearer(users.get(Caller.PATIENT));

            JsonNode someoneElse = problem(get("/api/v1/users/{id}", otherPatient.getId()).header(HttpHeaders.AUTHORIZATION, token));
            JsonNode nobody = problem(get("/api/v1/users/{id}", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, token));

            for (String field : new String[]{"type", "title", "status", "detail"}) {
                assertThat(someoneElse.get(field)).as(field).isEqualTo(nobody.get(field));
            }
            assertThat(someoneElse.get("status").asInt()).isEqualTo(404);
            assertThat(someoneElse.toString()).doesNotContain(otherPatient.getEmail());
        }

        @Test
        void providerCannotEnumeratePatients() throws Exception {
            mvc.perform(get("/api/v1/users/{id}", otherPatient.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.PROVIDER))))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.PROVIDER))))
                    .andExpect(status().isForbidden());
        }

        @Test
        void softDeletedUsersAreNotFoundEvenForAdmins() throws Exception {
            jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", otherPatient.getId());

            mvc.perform(get("/api/v1/users/{id}", otherPatient.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN))))
                    .andExpect(status().isNotFound());
        }

        @Test
        void forbiddenIsAProblemDocumentWithRequestId() throws Exception {
            mvc.perform(get("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.PATIENT))))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type").value("urn:dialink:problem:forbidden"))
                    .andExpect(jsonPath("$.requestId").exists());
        }
    }

    @Nested
    class AdminAccounts {

        @Test
        void invitedProviderChoosesTheirPasswordAndSignsInWithTheProviderRole() throws Exception {
            String email = uniqueEmail();
            String created = mvc.perform(post("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", email, "firstName", "Ngozi", "lastName", "Eze",
                                    "role", "PROVIDER"))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.user.role").value("PROVIDER"))
                    .andExpect(jsonPath("$.user.status").value("INVITED"))
                    .andExpect(jsonPath("$.user.firstName").value("Ngozi"))
                    .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                    .andExpect(jsonPath("$.invite.emailed").value(false))
                    .andReturn().getResponse().getContentAsString();
            String token = json.readTree(created).get("invite").get("token").asString();

            // Cannot sign in before accepting, with any password.
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                    .andExpect(status().isUnauthorized());

            mvc.perform(post("/api/v1/auth/accept-invite").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD))))
                    .andExpect(status().isNoContent());

            String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String payload = json.readTree(login).get("accessToken").asString().split("\\.")[1];
            assertThat(json.readTree(java.util.Base64.getUrlDecoder().decode(payload)).get("role").asString())
                    .isEqualTo("PROVIDER");
        }

        @Test
        void adminCannotSetThePassword() throws Exception {
            mvc.perform(post("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "password", PASSWORD,
                                    "firstName", "Ngozi", "lastName", "Eze", "role", "PROVIDER"))))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void unknownRoleIsRejected() throws Exception {
            mvc.perform(post("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", uniqueEmail(), "firstName", "A", "lastName", "B", "role", "ROOT"))))
                    .andExpect(status().isBadRequest());
        }

        @Test
        void duplicateEmailIsAConflict() throws Exception {
            mvc.perform(post("/api/v1/users").header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "email", otherPatient.getEmail().toUpperCase(), "firstName", "A", "lastName", "B", "role", "ADMIN"))))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    class Pagination {

        @Test
        void listUsesTheSpecEnvelope() throws Exception {
            mvc.perform(get("/api/v1/users").param("page", "0").param("size", "2")
                            .header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(2))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.totalElements").isNumber())
                    .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
        }

        @Test
        void sizeAbove100IsRejected() throws Exception {
            mvc.perform(get("/api/v1/users").param("size", "101")
                            .header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN))))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }

        @Test
        void negativePageIsRejected() throws Exception {
            mvc.perform(get("/api/v1/users").param("page", "-1")
                            .header(HttpHeaders.AUTHORIZATION, bearer(users.get(Caller.ADMIN))))
                    .andExpect(status().isBadRequest());
        }
    }

    // --- helpers --------------------------------------------------------------------------

    private User account(Role role) {
        return accounts.create(new NewAccount(uniqueEmail(), "Test", "User", null, role), PASSWORD);
    }

    private ProviderResponse providerProfileFor(User provider) {
        CreateProviderRequest request = new CreateProviderRequest(provider.getId(), "General practice",
                "LIC-" + UUID.randomUUID(), null, 5, "Africa/Lagos");
        return providerService.create(new CurrentUser(users.get(Caller.ADMIN).getId(), Role.ADMIN), request);
    }

    private static Map<String, Object> providerBody(UUID userId) {
        return Map.of("userId", userId, "specialty", "Dermatology", "licenseNumber", "LIC-" + UUID.randomUUID(),
                "timeZone", "Africa/Lagos");
    }

    private String bearer(User user) {
        return "Bearer " + accessTokens.issue(user);
    }

    private JsonNode problem(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString());
    }

    private static String uniqueEmail() {
        return "matrix-" + UUID.randomUUID() + "@example.com";
    }
}
