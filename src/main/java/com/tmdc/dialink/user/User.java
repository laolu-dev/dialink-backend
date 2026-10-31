package com.tmdc.dialink.user;

import com.tmdc.dialink.common.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * A login identity. Never returned from controllers (use DTOs) and has no toString,
 * so credentials and contact details cannot leak into logs.
 */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    private UUID id;

    @Column(nullable = false, length = 320)
    private String email;

    @Column(length = 32)
    private String phone;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    /** Null while {@link UserStatus#INVITED}, and for a patient who signed up with Google until they choose one. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private UserStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** When the person proved they own {@link #email}; null until then. Patients need it to book. */
    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    /**
     * Copied into every access token. Only the database changes it (UserRepository#endSessions),
     * never an entity save, so a stale entity cannot undo an increment.
     */
    @Column(name = "token_version", nullable = false, updatable = false)
    private int tokenVersion;

    /** Public signup only ever creates patients (spec 6); the address is not verified yet. */
    public static User newPatient(NewAccount account, String passwordHash, Instant now) {
        User user = create(account.withRole(Role.PATIENT), passwordHash, now);
        user.emailVerifiedAt = null;
        return user;
    }

    /**
     * A patient who signed up with Google: active, no password, and an address Google has
     * verified. Only reachable through {@link UserAccounts}.
     */
    static User googlePatient(NewAccount account, Instant now) {
        User user = blank(account.withRole(Role.PATIENT), now);
        user.status = UserStatus.ACTIVE;
        user.emailVerifiedAt = now;
        return user;
    }

    /**
     * Active account with a password and a trusted address (the first-admin bootstrap); any
     * role. Only reachable through {@link UserAccounts}.
     */
    static User create(NewAccount account, String passwordHash, Instant now) {
        User user = blank(account, now);
        user.passwordHash = passwordHash;
        user.status = UserStatus.ACTIVE;
        user.emailVerifiedAt = now;
        return user;
    }

    /** No password until the invite is accepted. */
    static User invited(NewAccount account, Instant now) {
        User user = blank(account, now);
        user.status = UserStatus.INVITED;
        return user;
    }

    private static User blank(NewAccount account, Instant now) {
        User user = new User();
        user.id = Ids.newId();
        user.email = account.email();
        user.firstName = account.firstName();
        user.lastName = account.lastName();
        user.phone = account.phone();
        user.role = account.role();
        user.mfaEnabled = false;
        user.createdAt = now;
        user.updatedAt = now;
        return user;
    }

    /**
     * Accepting an invite: the person's own password, and the account becomes usable. The
     * link reached them at this address (or through the admin who vouched for it), so the
     * address counts as verified.
     */
    void activate(String passwordHash, Instant now) {
        if (status != UserStatus.INVITED) {
            throw new IllegalStateException("Only invited accounts can be activated");
        }
        this.passwordHash = passwordHash;
        this.status = UserStatus.ACTIVE;
        markEmailVerified(now);
    }

    /**
     * A new password chosen by the person: after a reset link (which also proves the address)
     * or a change while signed in. The caller ends the account's sessions.
     */
    public void changePassword(String passwordHash, Instant now) {
        if (!canAuthenticate()) {
            throw new IllegalStateException("Only active accounts change their password");
        }
        this.passwordHash = passwordHash;
        this.updatedAt = now;
    }

    /** Opening a link sent to the address proves the person receives mail there. */
    public void markEmailVerified(Instant now) {
        if (emailVerifiedAt == null) {
            emailVerifiedAt = now;
        }
        this.updatedAt = now;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    /** Self-service or admin edit of contact details; a null argument leaves that field unchanged. */
    void updateDetails(String firstName, String lastName, String phone, Instant now) {
        if (firstName != null) {
            this.firstName = firstName;
        }
        if (lastName != null) {
            this.lastName = lastName;
        }
        if (phone != null) {
            this.phone = phone;
        }
        this.updatedAt = now;
    }

    public boolean isInvited() {
        return status == UserStatus.INVITED && deletedAt == null;
    }

    /** Providers and admins can see patient data, so they must use a second factor (OPEN_QUESTIONS #16). */
    public boolean requiresMfa() {
        return role == Role.PROVIDER || role == Role.ADMIN;
    }

    public void markMfaEnabled(boolean enabled, Instant now) {
        this.mfaEnabled = enabled;
        this.updatedAt = now;
    }

    /**
     * An admin's status change (AccountStatusService checks which moves are allowed). Every
     * status but ACTIVE stops the account's tokens at once (AccountStillValid).
     */
    public UserStatus changeStatus(UserStatus next, Instant now) {
        UserStatus previous = status;
        this.status = next;
        this.updatedAt = now;
        return previous;
    }

    public boolean canAuthenticate() {
        return status == UserStatus.ACTIVE && deletedAt == null;
    }
}
