package com.tmdc.dialink.user;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class UserDtos {

    private UserDtos() {
    }

    /** What a caller may see about a user account. Never includes the password hash. */
    public record UserDetails(UUID id, String email, String phone, Role role, UserStatus status, Instant createdAt) {

        static UserDetails of(User user) {
            return new UserDetails(user.getId(), user.getEmail(), user.getPhone(), user.getRole(),
                    user.getStatus(), user.getCreatedAt());
        }
    }

    /**
     * Admin-only account creation; the only way to create PROVIDER and ADMIN accounts (spec 6).
     * The admin hands the initial password to the user out of band.
     */
    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 12, max = 128) @Schema(minLength = 12, maxLength = 128) String password,
            @NotNull Role role,
            @Pattern(regexp = "^\\+[1-9]\\d{6,14}$", message = "must be E.164, e.g. +2348012345678")
            String phone
    ) {
        @Override
        public String toString() {
            return "CreateUserRequest[role=" + role + ", ***]";
        }
    }
}
