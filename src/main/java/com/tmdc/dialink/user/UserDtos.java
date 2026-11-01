package com.tmdc.dialink.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmdc.dialink.user.InviteService.IssuedInvite;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class UserDtos {

    /** E.164, e.g. +2348012345678. */
    public static final String PHONE = "^\\+[1-9]\\d{6,14}$";
    public static final String PHONE_MESSAGE = "must be E.164, e.g. +2348012345678";
    /** At least one non-space character. */
    public static final String NAME = ".*\\S.*";

    private UserDtos() {
    }

    /** What a caller may see about a user account. Never includes the password hash. */
    public record UserDetails(UUID id, String email, String firstName, String lastName, String phone,
                              Role role, UserStatus status, boolean mfaEnabled,
                              @Schema(description = "Whether the address is confirmed. Patients must confirm it before booking")
                              boolean emailVerified,
                              @Schema(description = "Whether the account has a password. False for a patient who signed up with Google until they set one (forgot-password)")
                              boolean passwordSet,
                              @Schema(description = "Whether a Google account is linked (POST /auth/google signs in; DELETE /auth/google unlinks)")
                              boolean googleLinked,
                              Instant createdAt) {

        static UserDetails of(User user, boolean googleLinked) {
            return new UserDetails(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName(),
                    user.getPhone(), user.getRole(), user.getStatus(), user.isMfaEnabled(), user.isEmailVerified(),
                    user.getPasswordHash() != null, googleLinked, user.getCreatedAt());
        }

        @Override
        public String toString() {
            return "UserDetails[id=" + id + ", role=" + role + ", ***]";
        }
    }

    /**
     * Admin-only account creation; the only way to create PROVIDER and ADMIN accounts (spec 6).
     * There is no password: the account is INVITED until the person accepts the invite.
     */
    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotNull Role role,
            @Pattern(regexp = PHONE, message = PHONE_MESSAGE) String phone
    ) {
        @Override
        public String toString() {
            return "CreateUserRequest[role=" + role + ", ***]";
        }
    }

    /** Partial update: omitted (null) fields stay as they are. */
    public record UpdateUserRequest(
            @Size(max = 100) @Pattern(regexp = NAME, message = "must not be blank") String firstName,
            @Size(max = 100) @Pattern(regexp = NAME, message = "must not be blank") String lastName,
            @Pattern(regexp = PHONE, message = PHONE_MESSAGE) String phone
    ) {
        @Override
        public String toString() {
            return "UpdateUserRequest[***]";
        }
    }

    /**
     * The invite that was issued. Until an email provider is configured, {@code acceptUrl}
     * and {@code token} are returned so the admin can pass the link on; once invites are
     * emailed, they are left out and {@code emailed} is true.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InviteDetails(
            Instant expiresAt,
            boolean emailed,
            @Schema(description = "Only when not emailed. Single use; give it only to the invited person.") String acceptUrl,
            @Schema(description = "Only when not emailed and no web app URL is configured") String token
    ) {
        static InviteDetails of(IssuedInvite invite, boolean emailed) {
            if (emailed) {
                return new InviteDetails(invite.expiresAt(), true, null, null);
            }
            return invite.acceptUrl() != null
                    ? new InviteDetails(invite.expiresAt(), false, invite.acceptUrl().toString(), null)
                    : new InviteDetails(invite.expiresAt(), false, null, invite.token());
        }

        @Override
        public String toString() {
            return "InviteDetails[expiresAt=" + expiresAt + ", emailed=" + emailed + ", ***]";
        }
    }

    public record CreatedUser(UserDetails user, InviteDetails invite) {
    }
}
