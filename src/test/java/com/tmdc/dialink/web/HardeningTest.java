package com.tmdc.dialink.web;

import com.tmdc.dialink.support.BookingFixtures;
import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec 11: security headers and what the actuator exposes. */
@AutoConfigureMockMvc
@Import(BookingFixtures.class)
class HardeningTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    BookingFixtures fixtures;

    @Test
    void everyResponseCarriesTheSecurityHeaders() throws Exception {
        for (String path : new String[]{"/api/v1/providers", "/actuator/health"}) {
            mvc.perform(get(path).secure(true))
                    .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                    .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"));
        }
    }

    @Test
    void hstsIsOnlySentOverHttps() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(header().doesNotExist("Strict-Transport-Security"));
    }

    @Test
    void healthAndInfoArePublicWithoutDetails() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/info")).andExpect(status().isOk());
    }

    @Test
    void metricsNeedAnAdmin() throws Exception {
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.account(Role.PATIENT))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, fixtures.bearer(fixtures.admin())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jvm.memory.used")));
    }

    @Test
    void sensitiveEndpointsAreNotExposedEvenToAdmins() throws Exception {
        String admin = fixtures.bearer(fixtures.admin());
        for (String path : new String[]{"/actuator/env", "/actuator/configprops", "/actuator/beans", "/actuator/heapdump",
                "/actuator/loggers", "/actuator/threaddump", "/actuator/mappings"}) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isNotFound());
        }
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }
}
