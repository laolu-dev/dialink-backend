package com.tmdc.dialink.mfa;

import com.tmdc.dialink.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/** A user's authenticator secret. Encrypted at rest; no toString, so it never reaches logs. */
@Entity
@Table(name = "mfa_credentials")
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MfaCredential {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "secret", nullable = false)
    private String secret;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "last_used_step")
    private Long lastUsedStep;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    static MfaCredential pending(UUID userId, String secret, Instant now) {
        MfaCredential credential = new MfaCredential();
        credential.userId = userId;
        credential.secret = secret;
        credential.createdAt = now;
        credential.updatedAt = now;
        return credential;
    }

    /** A new secret for an enrolment that was started but never confirmed. */
    void restart(String newSecret, Instant now) {
        secret = newSecret;
        lastUsedStep = null;
        updatedAt = now;
    }

    boolean isConfirmed() {
        return confirmedAt != null;
    }

    void used(long step, Instant now) {
        lastUsedStep = step;
        if (confirmedAt == null) {
            confirmedAt = now;
        }
        updatedAt = now;
    }
}
