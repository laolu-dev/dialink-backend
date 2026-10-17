package com.tmdc.dialink.env;

import com.tmdc.dialink.config.DeploymentEnvironment;
import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The testers' environment exposes API docs so features can be exercised from Swagger UI. */
@ActiveProfiles("dev")
@AutoConfigureMockMvc
class DevEnvironmentTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    DeploymentEnvironment environment;

    @Test
    void runsAsDev() {
        assertThat(environment).isEqualTo(DeploymentEnvironment.DEV);
    }

    @Test
    void apiDocsArePublic() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    @Test
    void otherRoutesStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v1/users")).andExpect(status().isForbidden());
    }
}
