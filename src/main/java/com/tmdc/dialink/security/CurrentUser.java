package com.tmdc.dialink.security;

import com.tmdc.dialink.auth.JwtSettings;
import com.tmdc.dialink.user.Role;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/** The authenticated caller, taken from a validated access token. Passed to services for ownership checks. */
public record CurrentUser(UUID id, Role role) {

    public static CurrentUser from(Jwt jwt) {
        return new CurrentUser(UUID.fromString(jwt.getSubject()), Role.valueOf(jwt.getClaimAsString(JwtSettings.ROLE_CLAIM)));
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    /** Admins may act on anyone; everyone else only on themselves. */
    public boolean canActOn(UUID userId) {
        return isAdmin() || id.equals(userId);
    }
}
