package com.tmdc.dialink.mfa;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Issued after a correct password; exchanged for tokens with a correct code. */
@Entity
@Table(name = "mfa_challenges")
@Getter(AccessLevel.PACKAGE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MfaChallenge {

    static final int MAX_ATTEMPTS = 5;

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "token_hash", nullable = false, length = 64, updatable = false)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8, updatable = false)
    private MfaStep purpose;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    static MfaChallenge issue(UUID userId, String tokenHash, MfaStep purpose, Instant expiresAt, Instant now) {
        MfaChallenge challenge = new MfaChallenge();
        challenge.id = Ids.newId();
        challenge.userId = userId;
        challenge.tokenHash = tokenHash;
        challenge.purpose = purpose;
        challenge.expiresAt = expiresAt;
        challenge.createdAt = now;
        return challenge;
    }

    boolean isOpen(Instant now) {
        return usedAt == null && now.isBefore(expiresAt) && attempts < MAX_ATTEMPTS;
    }

    void failedAttempt() {
        attempts++;
    }

    void use(Instant now) {
        usedAt = now;
    }
}
