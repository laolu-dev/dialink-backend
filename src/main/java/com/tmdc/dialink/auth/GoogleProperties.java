package com.tmdc.dialink.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Google sign-in for patients (OPEN_QUESTIONS #37). {@code clientIds} are the OAuth client IDs
 * of the mobile apps (Android and iOS), from {@code GOOGLE_CLIENT_IDS}; an ID token must be
 * issued to one of them. With none set, Google sign-in is off.
 */
@ConfigurationProperties(prefix = "dialink.google")
public record GoogleProperties(
        @DefaultValue List<String> clientIds,
        @DefaultValue("https://www.googleapis.com/oauth2/v3/certs") String jwkSetUri) {

    public GoogleProperties {
        clientIds = clientIds.stream().map(String::strip).filter(id -> !id.isEmpty()).toList();
    }

    public boolean enabled() {
        return !clientIds.isEmpty();
    }
}
