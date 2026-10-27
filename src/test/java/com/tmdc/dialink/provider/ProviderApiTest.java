package com.tmdc.dialink.provider;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class ProviderApiTest extends IntegrationTestBase {

    private static final String PASSWORD = "provider test password";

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
    private User provider;
    private User patient;
    private String providerId;

    @BeforeEach
    void setUp() throws Exception {
        admin = account(Role.ADMIN);
        provider = account(Role.PROVIDER);
        patient = account(Role.PATIENT);
        providerId = createProfile(provider, "LIC-" + UUID.randomUUID(), null);
    }

    // --- provider profiles ---------------------------------------------------------------

    @Test
    void createReturnsLocationAndShowsCredentialsToAdmin() throws Exception {
        User other = account(Role.PROVIDER);
        perform(admin, post("/api/v1/providers"), profileBody(other.getId(), "LIC-A-" + UUID.randomUUID(), "NPI-" + UUID.randomUUID().toString().substring(0, 8)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, org.hamcrest.Matchers.startsWith("/api/v1/providers/")))
                .andExpect(jsonPath("$.licenseNumber").exists())
                .andExpect(jsonPath("$.userId").value(other.getId().toString()))
                .andExpect(jsonPath("$.timeZone").value("Africa/Lagos"));
    }

    @Test
    void patientsSeeTheDirectoryButNotCredentialsWhileTheProviderSeesTheirOwn() throws Exception {
        perform(patient, get("/api/v1/providers/" + providerId), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specialty").value("General practice"))
                .andExpect(jsonPath("$.licenseNumber").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());
        perform(provider, get("/api/v1/providers/" + providerId), null)
                .andExpect(jsonPath("$.licenseNumber").exists());
        perform(patient, get("/api/v1/providers").param("size", "100"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].licenseNumber").isEmpty());
    }

    @Test
    void suspendedProvidersDisappearFromTheDirectoryExceptForAdmins() throws Exception {
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", provider.getId());

        perform(patient, get("/api/v1/providers/" + providerId), null).andExpect(status().isNotFound());
        perform(patient, get("/api/v1/providers/" + providerId + "/schedules"), null).andExpect(status().isNotFound());
        perform(admin, get("/api/v1/providers/" + providerId), null).andExpect(status().isOk());
    }

    @Test
    void profileCanOnlyBeAttachedToAProviderAccountOnce() throws Exception {
        perform(admin, post("/api/v1/providers"), profileBody(patient.getId(), "LIC-" + UUID.randomUUID(), null))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:not-a-provider-account"));
        perform(admin, post("/api/v1/providers"), profileBody(provider.getId(), "LIC-" + UUID.randomUUID(), null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:provider-profile-exists"));
    }

    @Test
    void licenseAndNpiAreUnique() throws Exception {
        String npi = "NPI-" + UUID.randomUUID().toString().substring(0, 8);
        String license = "LIC-U-" + UUID.randomUUID();
        createProfile(account(Role.PROVIDER), license, npi);

        perform(admin, post("/api/v1/providers"), profileBody(account(Role.PROVIDER).getId(), license, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:provider-credentials-taken"));
        perform(admin, post("/api/v1/providers"), profileBody(account(Role.PROVIDER).getId(), "LIC-" + UUID.randomUUID(), npi))
                .andExpect(status().isConflict());
    }

    @Test
    void timeZoneMustBeAnIanaZone() throws Exception {
        Map<String, Object> body = profileBody(account(Role.PROVIDER).getId(), "LIC-" + UUID.randomUUID(), null);
        body.put("timeZone", "Lagos");
        perform(admin, post("/api/v1/providers"), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:invalid-time-zone"));
    }

    @Test
    void adminCanReplaceAProfile() throws Exception {
        perform(admin, put("/api/v1/providers/" + providerId), Map.of("specialty", "Paediatrics",
                        "licenseNumber", "LIC-R-" + UUID.randomUUID(), "yearsExperience", 12, "timeZone", "Europe/London"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specialty").value("Paediatrics"))
                .andExpect(jsonPath("$.timeZone").value("Europe/London"));
    }

    // --- schedules -----------------------------------------------------------------------

    @Test
    void providerManagesTheirOwnWeek() throws Exception {
        String location = perform(provider, post(schedules()), window("MONDAY", "09:00", "12:00", 30))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dayOfWeek").value("MONDAY"))
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);
        String scheduleId = location.substring(location.lastIndexOf('/') + 1);
        // Touching windows are fine.
        perform(provider, post(schedules()), window("MONDAY", "12:00", "15:00", 20)).andExpect(status().isCreated());
        // Sunday is stored as 0, matching PostgreSQL's extract(dow).
        perform(provider, post(schedules()), window("SUNDAY", "10:00", "11:00", 15)).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT day_of_week FROM provider_schedules WHERE provider_id = ?::uuid AND slot_minutes = 15",
                Integer.class, providerId)).isZero();

        perform(patient, get(schedules()), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                // Sunday to Saturday, then by start time.
                .andExpect(jsonPath("$.items[0].dayOfWeek").value("SUNDAY"))
                .andExpect(jsonPath("$.items[1].dayOfWeek").value("MONDAY"))
                .andExpect(jsonPath("$.items[1].startTime").value("09:00:00"));

        perform(provider, put(schedules() + "/" + scheduleId), window("MONDAY", "08:00", "11:00", 30))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startTime").value("08:00:00"));
        perform(provider, delete(schedules() + "/" + scheduleId), null).andExpect(status().isNoContent());
        perform(provider, get(schedules()), null).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void overlappingWindowsOnTheSameDayAreRejected() throws Exception {
        perform(provider, post(schedules()), window("TUESDAY", "09:00", "12:00", 30)).andExpect(status().isCreated());

        perform(provider, post(schedules()), window("TUESDAY", "11:30", "13:00", 30))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:dialink:problem:schedule-overlap"));
        perform(provider, post(schedules()), window("WEDNESDAY", "11:30", "13:00", 30)).andExpect(status().isCreated());
    }

    @Test
    void updateCannotMoveAWindowOntoAnother() throws Exception {
        perform(provider, post(schedules()), window("FRIDAY", "09:00", "10:00", 30)).andExpect(status().isCreated());
        String location = perform(provider, post(schedules()), window("FRIDAY", "13:00", "14:00", 30))
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);

        perform(provider, put(location), window("FRIDAY", "09:30", "10:30", 30)).andExpect(status().isConflict());
        // Changing only its own slot length is not an overlap with itself.
        perform(provider, put(location), window("FRIDAY", "13:00", "14:00", 15)).andExpect(status().isOk());
    }

    @Test
    void anotherProviderCannotTouchTheSchedule() throws Exception {
        User other = account(Role.PROVIDER);
        createProfile(other, "LIC-" + UUID.randomUUID(), null);
        String location = perform(provider, post(schedules()), window("MONDAY", "09:00", "10:00", 30))
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);

        perform(other, post(schedules()), window("THURSDAY", "09:00", "10:00", 30)).andExpect(status().isForbidden());
        perform(other, put(location), window("MONDAY", "09:00", "10:00", 15)).andExpect(status().isForbidden());
        perform(other, delete(location), null).andExpect(status().isForbidden());
        perform(patient, delete(location), null).andExpect(status().isForbidden());
        perform(admin, delete(location), null).andExpect(status().isNoContent());
    }

    @Test
    void aWindowIsOnlyReachableThroughItsOwnProvider() throws Exception {
        User other = account(Role.PROVIDER);
        String otherProviderId = createProfile(other, "LIC-" + UUID.randomUUID(), null);
        String location = perform(provider, post(schedules()), window("MONDAY", "09:00", "10:00", 30))
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);
        String scheduleId = location.substring(location.lastIndexOf('/') + 1);

        // The other provider names their own profile in the path but this provider's window.
        perform(other, delete("/api/v1/providers/" + otherProviderId + "/schedules/" + scheduleId), null)
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_schedules WHERE id = ?::uuid", Integer.class, scheduleId))
                .isOne();
    }

    @Test
    void invalidWindowsAreRejected() throws Exception {
        perform(provider, post(schedules()), window("MONDAY", "12:00", "09:00", 30)).andExpect(status().isBadRequest());
        perform(provider, post(schedules()), window("MONDAY", "09:00", "09:20", 30)).andExpect(status().isBadRequest());
        perform(provider, post(schedules()), window("MONDAY", "09:00", "17:00", 3)).andExpect(status().isBadRequest());
        perform(provider, post(schedules()), window("FUNDAY", "09:00", "17:00", 30)).andExpect(status().isBadRequest());
    }

    @Test
    void unknownProviderIs404() throws Exception {
        perform(admin, post("/api/v1/providers/" + UUID.randomUUID() + "/schedules"), window("MONDAY", "09:00", "10:00", 30))
                .andExpect(status().isNotFound());
        perform(patient, get("/api/v1/providers/" + UUID.randomUUID()), null).andExpect(status().isNotFound());
    }

    // --- helpers -------------------------------------------------------------------------

    private String schedules() {
        return "/api/v1/providers/" + providerId + "/schedules";
    }

    private String createProfile(User owner, String license, String npi) throws Exception {
        String body = perform(admin, post("/api/v1/providers"), profileBody(owner.getId(), license, npi))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asString();
    }

    private static Map<String, Object> profileBody(UUID userId, String license, String npi) {
        Map<String, Object> body = new HashMap<>();
        body.put("userId", userId);
        body.put("specialty", "General practice");
        body.put("licenseNumber", license);
        body.put("yearsExperience", 5);
        body.put("timeZone", "Africa/Lagos");
        if (npi != null) {
            body.put("npiNumber", npi);
        }
        return body;
    }

    private static Map<String, Object> window(String day, String start, String end, int slotMinutes) {
        return Map.of("dayOfWeek", day, "startTime", start, "endTime", end, "slotMinutes", slotMinutes);
    }

    private ResultActions perform(User caller, MockHttpServletRequestBuilder request, Object body) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokens.issue(caller));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(request);
    }

    private User account(Role role) {
        return accounts.create(new NewAccount("prov-" + UUID.randomUUID() + "@example.com", "Test", "User", null, role), PASSWORD);
    }
}
