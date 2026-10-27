package com.tmdc.dialink.patient;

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
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 5 acceptance: PHI columns hold ciphertext when read directly with SQL (spec 5.3). */
@AutoConfigureMockMvc
class PatientProfileApiTest extends IntegrationTestBase {

    private static final String DOB = "1987-11-03";
    private static final String ADDRESS = "14 Awolowo Road, Ikoyi, Lagos";
    private static final String CONTACT_NAME = "Adaeze Okafor";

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

    private User patient;

    @BeforeEach
    void createPatient() {
        patient = accounts.create(new NewAccount("phi-" + UUID.randomUUID() + "@example.com", "Test", "User", null, Role.PATIENT), "phi test password");
    }

    @Test
    void phiColumnsAreCiphertextAtRestAndPlaintextThroughTheApi() throws Exception {
        putProfile(patient, fullProfile())
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/users/" + patient.getId() + "/patient-profile"));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT date_of_birth, address_encrypted, emergency_contact, gender FROM patient_profiles WHERE user_id = ?",
                patient.getId());
        for (String column : new String[]{"date_of_birth", "address_encrypted", "emergency_contact"}) {
            byte[] stored = (byte[]) row.get(column);
            String asText = new String(stored, StandardCharsets.UTF_8);
            assertThat(stored[0]).as(column + " key version").isEqualTo((byte) 1);
            assertThat(stored.length).as(column + " has nonce and tag").isGreaterThan(1 + 12 + 16);
            assertThat(asText).as(column).doesNotContain(DOB, "Awolowo", "Adaeze", "+2348031234567");
        }
        // Not PHI under spec 5.3, stored as given.
        assertThat(row.get("gender")).isEqualTo("female");

        mvc.perform(get("/api/v1/users/{id}/patient-profile", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dateOfBirth").value(DOB))
                .andExpect(jsonPath("$.address").value(ADDRESS))
                .andExpect(jsonPath("$.emergencyContact.name").value(CONTACT_NAME))
                .andExpect(jsonPath("$.emergencyContact.phone").value("+2348031234567"));
    }

    @Test
    void equalValuesForTwoPatientsProduceDifferentCiphertexts() throws Exception {
        User other = accounts.create(new NewAccount("phi-" + UUID.randomUUID() + "@example.com", "Test", "User", null, Role.PATIENT), "phi test password");
        putProfile(patient, Map.of("dateOfBirth", DOB)).andExpect(status().isCreated());
        putProfile(other, Map.of("dateOfBirth", DOB)).andExpect(status().isCreated());

        byte[] first = jdbc.queryForObject("SELECT date_of_birth FROM patient_profiles WHERE user_id = ?", byte[].class, patient.getId());
        byte[] second = jdbc.queryForObject("SELECT date_of_birth FROM patient_profiles WHERE user_id = ?", byte[].class, other.getId());
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void putReplacesTheWholeProfileAndReturns200AfterCreation() throws Exception {
        putProfile(patient, fullProfile()).andExpect(status().isCreated());

        putProfile(patient, Map.of("gender", "female"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").doesNotExist())
                .andExpect(jsonPath("$.dateOfBirth").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT address_encrypted IS NULL FROM patient_profiles WHERE user_id = ?",
                Boolean.class, patient.getId())).isTrue();
    }

    @Test
    void validationErrorsNeverEchoTheSubmittedValues() throws Exception {
        putProfile(patient, Map.of("dateOfBirth", "2999-01-01",
                        "emergencyContact", Map.of("name", "Adaeze Okafor", "phone", "08031234567")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").isNotEmpty())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain("2999-01-01", "08031234567", "Adaeze"));
    }

    @Test
    void unknownPropertiesAreRejected() throws Exception {
        putProfile(patient, Map.of("gender", "female", "bloodType", "O+")).andExpect(status().isBadRequest());
    }

    @Test
    void anAdminAccountHasNoPatientProfile() throws Exception {
        User admin = accounts.create(new NewAccount("phi-admin-" + UUID.randomUUID() + "@example.com", "Test", "User", null, Role.ADMIN), "phi test password");
        putProfile(admin, Map.of("gender", "male")).andExpect(status().isNotFound());
    }

    @Test
    void profileOfAPatientWithoutOneIs404() throws Exception {
        mvc.perform(get("/api/v1/users/{id}/patient-profile", patient.getId()).header(HttpHeaders.AUTHORIZATION, bearer(patient)))
                .andExpect(status().isNotFound());
    }

    private ResultActions putProfile(User caller, Map<String, ?> body) throws Exception {
        return mvc.perform(put("/api/v1/users/{id}/patient-profile", caller.getId())
                .header(HttpHeaders.AUTHORIZATION, bearer(caller))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private static Map<String, Object> fullProfile() {
        return Map.of("dateOfBirth", DOB, "gender", "female", "address", ADDRESS,
                "emergencyContact", Map.of("name", CONTACT_NAME, "phone", "+2348031234567", "relationship", "sister"));
    }

    private String bearer(User user) {
        return "Bearer " + accessTokens.issue(user);
    }
}
