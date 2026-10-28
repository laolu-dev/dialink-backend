package com.tmdc.dialink.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.util.List;

/**
 * Browser origins allowed to call the API (spec 11): the admin and provider web apps, from
 * {@code CORS_ALLOWED_ORIGINS} (comma-separated). Empty means no cross-origin access at all.
 * Startup fails on a wildcard, a path, or plain http other than localhost, because these
 * origins may send credentials (the refresh cookie).
 */
@ConfigurationProperties(prefix = "dialink.cors")
public record CorsProperties(@DefaultValue List<String> allowedOrigins) {

    public CorsProperties {
        allowedOrigins = allowedOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
        for (String origin : allowedOrigins) {
            validate(origin);
        }
    }

    private static void validate(String origin) {
        if (origin.contains("*")) {
            throw new IllegalArgumentException("CORS origin must not contain a wildcard: " + origin);
        }
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("CORS origin is not a valid URL: " + origin);
        }
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        boolean schemeOk = "https".equals(uri.getScheme()) || ("http".equals(uri.getScheme()) && local);
        boolean bareOrigin = uri.getHost() != null && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getUserInfo() == null;
        if (!schemeOk || !bareOrigin) {
            throw new IllegalArgumentException(
                    "CORS origin must be https://host[:port] (http only for localhost), without a path: " + origin);
        }
    }
}
