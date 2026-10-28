package com.tmdc.dialink.auth;

import com.tmdc.dialink.support.IntegrationTestBase;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.UserAccounts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Browser sessions: the refresh token lives in an HttpOnly cookie, never in a body page scripts
 * can read. Uses a patient (no MFA step); MfaFlowTest covers the cookie after MFA.
 */
@AutoConfigureMockMvc
class WebRefreshCookieTest extends IntegrationTestBase {

    private static final String PASSWORD = "web cookie password";

    @Autowired
    MockMvc mvc;

    @Autowired
    UserAccounts accounts;

    @Autowired
    JsonMapper json;

    private String email;

    @BeforeEach
    void createUser() {
        email = "web-" + UUID.randomUUID() + "@example.com";
        accounts.create(new NewAccount(email, "Web", "User", null, Role.PATIENT), PASSWORD);
    }

    @Test
    void webLoginSetsAHardenedCookieAndKeepsTheTokenOutOfTheBody() throws Exception {
        MockHttpServletResponse response = webLogin().andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").exists())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse();

        String setCookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .startsWith(RefreshCookie.NAME + "=")
                .contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth", "Max-Age=1209600");
    }

    @Test
    void refreshRotatesTheCookieAndTheOldOneIsReuseDetected() throws Exception {
        Cookie first = cookieOf(webLogin().andReturn().getResponse());

        MockHttpServletResponse refreshed = webRefresh(first).andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse();
        Cookie second = cookieOf(refreshed);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        // Replaying the rotated cookie is theft: every session ends, including the new one.
        webRefresh(first).andExpect(status().isUnauthorized());
        webRefresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void theCookieIsIgnoredWithoutTheWebClientHeader() throws Exception {
        Cookie cookie = cookieOf(webLogin().andReturn().getResponse());

        // What a cross-site form post would look like: cookie attached, no custom header possible.
        mvc.perform(post("/api/v1/auth/refresh").cookie(cookie)).andExpect(status().isUnauthorized());
        // And the session is still intact afterwards.
        webRefresh(cookie).andExpect(status().isOk());
    }

    @Test
    void webLogoutRevokesTheSessionAndClearsTheCookie() throws Exception {
        Cookie cookie = cookieOf(webLogin().andReturn().getResponse());

        String cleared = mvc.perform(post("/api/v1/auth/logout").header(RefreshCookie.CLIENT_HEADER, "web").cookie(cookie))
                .andExpect(status().isNoContent())
                .andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cleared).startsWith(RefreshCookie.NAME + "=;").contains("Max-Age=0");
        webRefresh(cookie).andExpect(status().isUnauthorized());
    }

    @Test
    void mobileClientsStillGetTheTokenInTheBodyAndNoCookie() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").exists())
                .andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test
    void refreshWithNoTokenAtAllIs401() throws Exception {
        mvc.perform(post("/api/v1/auth/refresh").header(RefreshCookie.CLIENT_HEADER, "web"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions webLogin() throws Exception {
        return mvc.perform(post("/api/v1/auth/login").header(RefreshCookie.CLIENT_HEADER, "web")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))));
    }

    private ResultActions webRefresh(Cookie cookie) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").header(RefreshCookie.CLIENT_HEADER, "web").cookie(cookie));
    }

    private static Cookie cookieOf(MockHttpServletResponse response) {
        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        String value = header.substring(RefreshCookie.NAME.length() + 1, header.indexOf(';'));
        return new Cookie(RefreshCookie.NAME, value);
    }
}
