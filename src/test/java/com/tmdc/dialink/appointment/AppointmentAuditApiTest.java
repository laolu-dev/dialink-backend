package com.tmdc.dialink.appointment;

import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.BookingFixtures.Provider;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Admins read an appointment's audit trail, deleted ones included. */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class AppointmentAuditApiTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    BookingFixtures fixtures;

    @Test
    void theTrailListsEveryChangeInOrderWithWhoDidIt() throws Exception {
        User patient = fixtures.account(Role.PATIENT);
        Provider provider = fixtures.provider();
        String body = mvc.perform(post("/api/v1/appointments").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("providerId", provider.profileId(),
                                "startTime", BookingFixtures.slot(3, 9, 0).toString()))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(body).get("id").asString());
        mvc.perform(patch("/api/v1/appointments/{id}/confirm", id).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(provider.user())))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/appointments/{id}", id).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.admin())))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/appointments/{id}/audit", id).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].oldStatus").doesNotExist())
                .andExpect(jsonPath("$[0].newStatus").value("REQUESTED"))
                .andExpect(jsonPath("$[0].changedBy").value(patient.getId().toString()))
                .andExpect(jsonPath("$[1].newStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$[1].changedBy").value(provider.user().getId().toString()))
                .andExpect(jsonPath("$[2].oldStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$[2].newStatus").value("CANCELLED"))
                .andExpect(jsonPath("$[2].requestId").exists());

        mvc.perform(get("/api/v1/appointments/{id}/audit", id).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(patient)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/appointments/{id}/audit", id).header(HttpHeaders.AUTHORIZATION, fixtures.bearer(provider.user())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/appointments/{id}/audit", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.admin())))
                .andExpect(status().isNotFound());
    }
}
