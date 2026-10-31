package com.tmdc.dialink.user;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;

/**
 * Links in account emails. Patients open them in the mobile app ({@code PATIENT_LINK_BASE_URL},
 * a universal or app link); providers and admins in the web app ({@code WEB_BASE_URL}). The
 * token goes in the URL fragment, which browsers never send to a server, so it stays out of
 * web server and proxy logs.
 */
@Component
public class AccountLinks {

    private final String webBaseUrl;
    private final String patientBaseUrl;

    public AccountLinks(@Value("${dialink.web.base-url:}") String webBaseUrl,
                        @Value("${dialink.web.patient-base-url:}") String patientBaseUrl) {
        this.webBaseUrl = trimSlash(webBaseUrl);
        this.patientBaseUrl = StringUtils.hasText(patientBaseUrl) ? trimSlash(patientBaseUrl) : this.webBaseUrl;
    }

    /** {@code <base>/<path>#token=<token>}, or null when no base URL is configured for the role. */
    public URI link(Role role, String path, String token) {
        String base = role == Role.PATIENT ? patientBaseUrl : webBaseUrl;
        return StringUtils.hasText(base) ? URI.create(base + "/" + path + "#token=" + token) : null;
    }

    /** The paragraph that gets the person to the link, or to the bare code when there is no link. */
    public String instruction(Role role, String path, String token, String action) {
        URI link = link(role, path, token);
        return link != null
                ? "Open this link to " + action + ":\n\n" + link
                : "Enter this code in the Dialink app to " + action + ":\n\n" + token;
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
