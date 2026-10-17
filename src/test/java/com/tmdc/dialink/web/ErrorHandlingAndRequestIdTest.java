package com.tmdc.dialink.web;

import com.tmdc.dialink.support.IntegrationTestBase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@Import(ErrorHandlingAndRequestIdTest.ProbeController.class)
@WithMockUser
class ErrorHandlingAndRequestIdTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void generatesRequestIdWhenAbsent() throws Exception {
        MvcResult result = mvc.perform(get("/test-probe/ok"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getHeader(RequestIdFilter.HEADER))
                .matches("[0-9a-f-]{36}");
    }

    @Test
    void echoesValidIncomingRequestId() throws Exception {
        mvc.perform(get("/test-probe/ok").header(RequestIdFilter.HEADER, "abc-123"))
                .andExpect(header().string(RequestIdFilter.HEADER, "abc-123"));
    }

    @Test
    void replacesUnsafeIncomingRequestId() throws Exception {
        mvc.perform(get("/test-probe/ok").header(RequestIdFilter.HEADER, "bad\nid"))
                .andExpect(header().string(RequestIdFilter.HEADER, not("bad\nid")));
    }

    @Test
    void unexpectedExceptionReturnsGenericProblemWithoutInternals() throws Exception {
        mvc.perform(get("/test-probe/boom").header(RequestIdFilter.HEADER, "req-500"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred."))
                .andExpect(jsonPath("$.instance").value("/test-probe/boom"))
                .andExpect(jsonPath("$.requestId").value("req-500"))
                .andExpect(content().string(not(containsString("secret-internal-detail"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }

    @Test
    void validationErrorsListFieldsWithoutEchoingValues() throws Exception {
        mvc.perform(post("/test-probe/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("name"))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @Test
    void unknownJsonPropertiesAreRejected() throws Exception {
        mvc.perform(post("/test-probe/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ok\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @Test
    void unknownRouteReturnsProblem404() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @RestController
    static class ProbeController {

        record Payload(@NotBlank String name) {
        }

        @GetMapping("/test-probe/ok")
        String ok() {
            return "ok";
        }

        @GetMapping("/test-probe/boom")
        String boom() {
            throw new IllegalStateException("secret-internal-detail");
        }

        @PostMapping("/test-probe/validate")
        String validate(@Valid @RequestBody Payload payload) {
            return payload.name();
        }
    }
}
