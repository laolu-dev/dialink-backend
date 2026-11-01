package com.tmdc.dialink.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Google sign-in for patients (OPEN_QUESTIONS #37). {@code clientIds}, from
 * {@code GOOGLE_CLIENT_IDS}, are the OAuth client IDs an ID token may be issued to: the Web
 * client (Android tokens carry it, via {@code serverClientId}) and the iOS client. With none
 * set, Google sign-in is off.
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
