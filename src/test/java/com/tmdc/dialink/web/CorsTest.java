package com.tmdc.dialink.web;

import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec 11: an explicit origin allow-list, with credentials, and nothing for anyone else. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "dialink.cors.allowed-origins=https://admin.example.test, https://provider.example.test")
class CorsTest extends IntegrationTestBase {

    private static final String ALLOWED = "https://admin.example.test";

    @Autowired
    MockMvc mvc;

    @Test
    void anAllowedOriginsPreflightSucceedsWithCredentials() throws Exception {
        mvc.perform(preflight(ALLOWED, "POST", "content-type,idempotency-key,x-dialink-client"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsStringIgnoringCase("idempotency-key")));
        mvc.perform(preflight("https://provider.example.test", "PATCH", "authorization")).andExpect(status().isOk());
    }

    @Test
    void anyOtherOriginIsRefused() throws Exception {
        for (String origin : new String[]{"https://evil.example", "http://admin.example.test", "https://admin.example.test.evil.example"}) {
            mvc.perform(preflight(origin, "POST", "content-type"))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        }
    }

    @Test
    void responsesExposeTheHeadersTheAppsRead() throws Exception {
        mvc.perform(get("/api/v1/providers").header(HttpHeaders.ORIGIN, ALLOWED))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, containsString("Retry-After")));
    }

    @Test
    void unlistedHeadersAreNotAllowed() throws Exception {
        mvc.perform(preflight(ALLOWED, "POST", "x-something-else")).andExpect(status().isForbidden());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder preflight(
            String origin, String method, String headers) {
        return options("/api/v1/auth/login")
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers);
    }
}
