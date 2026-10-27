package com.tmdc.dialink.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * Refresh token transport for browsers. A web client opts in with {@code X-Dialink-Client: web};
 * its refresh token then lives in an HttpOnly cookie that page scripts cannot read, so an
 * XSS bug cannot steal it. The cookie is only honoured together with that header: a
 * cross-site form cannot set a custom header, and a cross-site script would need a CORS
 * grant, so the cookie cannot be ridden by CSRF even where SameSite is not enforced.
 * Mobile clients keep sending and receiving the token in the JSON body.
 */
public final class RefreshCookie {

    public static final String CLIENT_HEADER = "X-Dialink-Client";
    public static final String WEB = "web";
    public static final String NAME = "dialink_refresh";
    private static final String PATH = "/api/v1/auth";

    private RefreshCookie() {
    }

    public static boolean isWebClient(String clientHeader) {
        return WEB.equalsIgnoreCase(clientHeader);
    }

    public static Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(c -> NAME.equals(c.getName()) && !c.getValue().isBlank())
                .map(Cookie::getValue)
                .findFirst();
    }

    public static ResponseCookie issue(String refreshToken) {
        return base(refreshToken).maxAge(RefreshTokenService.TTL).build();
    }

    public static ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(PATH);
    }
}
