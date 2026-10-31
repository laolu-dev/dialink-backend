package com.tmdc.dialink.provider;

import com.tmdc.dialink.provider.ProviderDtos.CreateProviderRequest;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Patients find providers by specialty or name. */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class ProviderSearchTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    ProviderService providers;

    @Autowired
    BookingFixtures fixtures;

    /** Unique per test, so other test classes' providers never match. */
    private String tag;
    private User patient;

    @BeforeEach
    void setUp() {
        tag = "t" + UUID.randomUUID().toString().substring(0, 8);
        patient = fixtures.account(Role.PATIENT);
    }

    @Test
    void filtersBySpecialtyAndNameIgnoringCaseAndPosition() throws Exception {
        UUID ada = provider("Ada", "Okafor" + tag, "Paediatric Cardiology");
        UUID bayo = provider("Bayo", "Adeyemi" + tag, "Cardiology");
        provider("Chi", "Nwosu" + tag, "Dermatology");

        assertThat(search("name=" + tag)).hasSize(3);
        assertThat(search("name=" + tag + "&specialty=CARDIO")).containsExactlyInAnyOrder(ada, bayo);
        assertThat(search("name=ada okafor" + tag.toUpperCase())).containsExactly(ada);
        assertThat(search("name=" + tag + "&specialty=dermatology&size=1")).hasSize(1);
        assertThat(search("name=" + tag + "&specialty=Oncology")).isEmpty();
    }

    @Test
    void wildcardsInTheFilterAreTakenLiterally() throws Exception {
        provider("Dele", "Bello" + tag, "General practice");

        assertThat(search("name=" + tag + "&specialty=%")).isEmpty();
        assertThat(search("name=" + tag + "&specialty=_")).isEmpty();
        assertThat(search("name=%" + tag.substring(1))).isEmpty();
        assertThat(search("name=" + tag + "&specialty=general%practice")).isEmpty();
        assertThat(search("name=" + tag + "&specialty=general practice")).hasSize(1);
    }

    @Test
    void suspendedProvidersNeverMatch() throws Exception {
        UUID ngozi = provider("Ngozi", "Eze" + tag, "Cardiology");
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = "
                + "(SELECT user_id FROM provider_profiles WHERE id = ?)", ngozi);

        assertThat(search("name=" + tag)).isEmpty();
    }

    @Test
    void theSpecialtyListHasEachBookableSpecialtyOnce() throws Exception {
        String rare = "Specialty " + tag;
        provider("Efe", "One" + tag, rare);
        provider("Femi", "Two" + tag, rare);

        String body = mvc.perform(get("/api/v1/providers/specialties").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> specialties = new ArrayList<>();
        json.readTree(body).forEach(node -> specialties.add(node.asString()));
        assertThat(specialties).containsOnlyOnce(rare);
    }

    @Test
    void anOverlongFilterIsRejected() throws Exception {
        mvc.perform(get("/api/v1/providers").param("name", "x".repeat(101)).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient)))
                .andExpect(status().isBadRequest());
    }

    private UUID provider(String first, String last, String specialty) {
        User user = accounts.create(new NewAccount("search-" + UUID.randomUUID() + "@example.com", first, last, null,
                Role.PROVIDER), BookingFixtures.PASSWORD);
        return providers.create(new CurrentUser(fixtures.admin().getId(), Role.ADMIN), new CreateProviderRequest(
                user.getId(), specialty, "LIC-" + UUID.randomUUID(), null, null, "Africa/Lagos")).id();
    }

    private List<UUID> search(String query) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/v1/providers").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient));
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            request.param(parts[0], parts[1]);
        }
        String body = mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<UUID> ids = new ArrayList<>();
        for (JsonNode item : json.readTree(body).get("items")) {
            ids.add(UUID.fromString(item.get("id").asString()));
        }
        return ids;
    }
}
