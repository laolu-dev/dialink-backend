package com.tmdc.dialink.auth;

import com.tmdc.dialink.mfa.MfaStep;
import jakarta.validation.constraints.AssertTrue;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmdc.dialink.user.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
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

    public record ForgotPasswordRequest(@NotBlank @Size(max = 320) String email) {
        @Override
        public String toString() {
            return "ForgotPasswordRequest[***]";
        }
    }

    /** The token from the reset link, and the new password. */
    public record ResetPasswordRequest(
            @NotBlank @Size(max = 128) String token,
            @NotBlank @Size(min = 12, max = 128) @Schema(minLength = 12, maxLength = 128) String password
    ) {
        @Override
        public String toString() {
            return "ResetPasswordRequest[***]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 128) String currentPassword,
            @NotBlank @Size(min = 12, max = 128) @Schema(minLength = 12, maxLength = 128) String newPassword
    ) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[***]";
        }
    }

    /** The token from a verification link. */
    @Schema(description = "The ID token from Google Sign-In on the device")
    public record GoogleSignInRequest(@NotBlank @Size(max = 4096) String idToken) {
        @Override
        public String toString() {
            return "GoogleSignInRequest[***]";
        }
    }

    public record VerifyEmailRequest(@NotBlank @Size(max = 128) String token) {
        @Override
        public String toString() {
            return "VerifyEmailRequest[***]";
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
            long refreshExpiresIn,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "After MFA enrolment only: one-time recovery codes. Shown once; the user must store them safely")
            List<String> recoveryCodes,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Schema(description = "After signing in with a recovery code only: how many unused codes are left")
            Integer recoveryCodesRemaining
    ) {
        static TokenResponse bearer(String accessToken, String refreshToken) {
            return new TokenResponse(accessToken, "Bearer", AccessTokenService.TTL.toSeconds(),
                    refreshToken, RefreshTokenService.TTL.toSeconds(), null, null);
        }

        TokenResponse withRecovery(List<String> codes, Integer remaining) {
            return new TokenResponse(accessToken, tokenType, expiresIn, refreshToken, refreshExpiresIn, codes, remaining);
        }

        public TokenResponse withoutRefreshToken() {
            return new TokenResponse(accessToken, tokenType, expiresIn, null, refreshExpiresIn, recoveryCodes,
                    recoveryCodesRemaining);
        }

        @Override
        public String toString() {
            return "TokenResponse[***]";
        }
    }

    @Schema(description = "Returned by login instead of tokens for providers and admins: the next MFA step")
    public record MfaChallengeResponse(
            @Schema(description = "ENROLL: set up an authenticator (POST /auth/mfa/enroll, then /auth/mfa/confirm). VERIFY: enter its code (POST /auth/mfa/verify)")
            MfaStep mfaRequired,
            @Schema(description = "Pass to the MFA endpoints. Single use, valid for expiresIn seconds")
            String mfaToken,
            long expiresIn
    ) {
        @Override
        public String toString() {
            return "MfaChallengeResponse[" + mfaRequired + ", ***]";
        }
    }

    public record MfaEnrollRequest(@NotBlank @Size(max = 128) String mfaToken) {
        @Override
        public String toString() {
            return "MfaEnrollRequest[***]";
        }
    }

    @Schema(description = "Show otpauthUri as a QR code; secret is for typing in by hand. Never store or log either")
    public record MfaEnrollmentResponse(String secret, String otpauthUri, String issuer, String accountName,
                                        int digits, int periodSeconds) {
        @Override
        public String toString() {
            return "MfaEnrollmentResponse[***]";
        }
    }

    public record MfaConfirmRequest(
            @NotBlank @Size(max = 128) String mfaToken,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "must be 6 digits") String code
    ) {
        @Override
        public String toString() {
            return "MfaConfirmRequest[***]";
        }
    }

    @Schema(description = "Exactly one of code (from the authenticator) or recoveryCode")
    public record MfaVerifyRequest(
            @NotBlank @Size(max = 128) String mfaToken,
            @Pattern(regexp = "\\d{6}", message = "must be 6 digits") String code,
            @Size(max = 32) String recoveryCode
    ) {
        @AssertTrue(message = "give exactly one of code or recoveryCode")
        @Schema(hidden = true)
        public boolean isExactlyOneFactor() {
            return (code == null) != (recoveryCode == null || recoveryCode.isBlank());
        }

        @Override
        public String toString() {
            return "MfaVerifyRequest[***]";
        }
    }

    public record MfaCodeRequest(@NotBlank @Pattern(regexp = "\\d{6}", message = "must be 6 digits") String code) {
        @Override
        public String toString() {
            return "MfaCodeRequest[***]";
        }
    }

    public record RecoveryCodesResponse(List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "RecoveryCodesResponse[***]";
        }
    }

    public record UserResponse(UUID id, String email, String firstName, String lastName, Role role,
                               @Schema(description = "False after signup: a link to confirm the address was emailed. Booking needs it")
                               boolean emailVerified,
                               Instant createdAt) {
        @Override
        public String toString() {
            return "UserResponse[id=" + id + ", ***]";
        }
    }
}
