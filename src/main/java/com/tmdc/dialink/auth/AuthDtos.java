package com.tmdc.dialink.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmdc.dialink.user.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/**
 * Request and response bodies for /api/v1/auth. Request records override toString so a
 * password or token can never be written to a log by accident.
 */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record SignupRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 12, max = 128) @Schema(minLength = 12, maxLength = 128) String password,
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @Pattern(regexp = "^\\+[1-9]\\d{6,14}$", message = "must be E.164, e.g. +2348012345678")
            String phone
    ) {
        @Override
        public String toString() {
            return "SignupRequest[***]";
        }
    }

    public record LoginRequest(
            @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 128) String password
    ) {
        @Override
        public String toString() {
            return "LoginRequest[***]";
        }
    }

    /** The token from the invite link, and the password the person chooses. */
    public record AcceptInviteRequest(
            @NotBlank @Size(max = 128) String token,
            @NotBlank @Size(min = 12, max = 128) @Schema(minLength = 12, maxLength = 128) String password
    ) {
        @Override
        public String toString() {
            return "AcceptInviteRequest[***]";
        }
    }

    /** {@code refreshToken} may be omitted by web clients, whose token is in the refresh cookie. */
    public record RefreshRequest(@Size(max = 128) String refreshToken) {
        @Override
        public String toString() {
            return "RefreshRequest[***]";
        }
    }

    public record TokenResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "Omitted for web clients (X-Dialink-Client: web): it is set as an HttpOnly cookie instead")
            String refreshToken,
            long refreshExpiresIn
    ) {
        static TokenResponse bearer(String accessToken, String refreshToken) {
            return new TokenResponse(accessToken, "Bearer", AccessTokenService.TTL.toSeconds(),
                    refreshToken, RefreshTokenService.TTL.toSeconds());
        }

        public TokenResponse withoutRefreshToken() {
            return new TokenResponse(accessToken, tokenType, expiresIn, null, refreshExpiresIn);
        }

        @Override
        public String toString() {
            return "TokenResponse[***]";
        }
    }

    public record UserResponse(UUID id, String email, String firstName, String lastName, Role role, Instant createdAt) {
        @Override
        public String toString() {
            return "UserResponse[id=" + id + ", ***]";
        }
    }
}
