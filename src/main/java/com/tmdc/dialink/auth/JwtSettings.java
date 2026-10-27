package com.tmdc.dialink.auth;

import com.tmdc.dialink.config.DeploymentEnvironment;

import java.util.Locale;

/**
 * Per-environment token identity. Each environment also has its own JWT_SECRET, so a
 * dev token is rejected by prod on the signature; the issuer check is defence in depth.
 */
public record JwtSettings(String issuer) {

    public static final String AUDIENCE = "dialink-api";
    public static final String ROLE_CLAIM = "role";

    public static JwtSettings forEnvironment(DeploymentEnvironment environment) {
        return new JwtSettings("dialink-" + environment.name().toLowerCase(Locale.ROOT));
    }
}
