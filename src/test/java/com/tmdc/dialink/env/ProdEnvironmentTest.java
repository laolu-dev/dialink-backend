package com.tmdc.dialink.env;

import com.tmdc.dialink.config.DeploymentEnvironment;
import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Production never serves API docs, to anonymous or authenticated callers. */
@ActiveProfiles("prod")
// The test profile's EMAIL_PROVIDER=log is refused in prod (MailTransportsTest); prod defaults to none.
@TestPropertySource(properties = "dialink.email.provider=none")
@AutoConfigureMockMvc
class ProdEnvironmentTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    DeploymentEnvironment environment;

    @Test
    void runsAsProd() {
        assertThat(environment).isEqualTo(DeploymentEnvironment.PROD);
    }

    @Test
    void apiDocsAreNotPublic() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser
    void apiDocsAreDisabledEvenWhenAuthenticated() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }
}
