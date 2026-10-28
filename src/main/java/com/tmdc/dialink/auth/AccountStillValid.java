package com.tmdc.dialink.auth;

import com.tmdc.dialink.user.UserStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;
import java.util.UUID;

/**
 * Checks the account behind an access token on every request (OPEN_QUESTIONS #15, option c).
 * A valid signature is not enough: the account must still exist, be ACTIVE, have the role
 * the token claims, and the token's version must match the account's (ending all sessions
 * increments it). So a
 * suspension, role change, deletion, sign-out-everywhere or MFA reset takes effect at once
 * instead of when the token expires (up to 15 minutes). One primary-key read per request.
 */
class AccountStillValid implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2TokenValidatorResult REJECTED = OAuth2TokenValidatorResult.failure(
            new OAuth2Error("invalid_token", "The session is no longer valid", null));

    private final JdbcTemplate jdbc;

    AccountStillValid(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Account(String role, String status, boolean deleted, int tokenVersion) {
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        UUID userId;
        try {
            userId = UUID.fromString(token.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            return REJECTED;
        }
        List<Account> rows = jdbc.query(
                "SELECT role, status, deleted_at IS NOT NULL, token_version FROM users WHERE id = ?",
                (rs, n) -> new Account(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getInt(4)), userId);
        if (rows.isEmpty()) {
            return REJECTED;
        }
        Account account = rows.getFirst();
        Object version = token.getClaim(JwtSettings.TOKEN_VERSION_CLAIM);
        boolean valid = !account.deleted()
                && UserStatus.ACTIVE.name().equals(account.status())
                && account.role().equals(token.getClaimAsString(JwtSettings.ROLE_CLAIM))
                && version instanceof Number number && number.longValue() == account.tokenVersion();
        return valid ? OAuth2TokenValidatorResult.success() : REJECTED;
    }
}
