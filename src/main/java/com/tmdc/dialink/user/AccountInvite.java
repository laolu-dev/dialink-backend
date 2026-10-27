package com.tmdc.dialink.user;

import com.tmdc.dialink.common.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** A one-time invitation to set a password. Only the SHA-256 hash of the token is stored. */
@Entity
@Table(name = "account_invites")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountInvite {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "token_hash", nullable = false, length = 64, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    static AccountInvite create(UUID userId, String tokenHash, Instant expiresAt, UUID createdBy, Instant now) {
        AccountInvite invite = new AccountInvite();
        invite.id = Ids.newId();
        invite.userId = userId;
        invite.tokenHash = tokenHash;
        invite.expiresAt = expiresAt;
        invite.createdBy = createdBy;
        invite.createdAt = now;
        return invite;
    }

    boolean isUsableAt(Instant now) {
        return usedAt == null && revokedAt == null && now.isBefore(expiresAt);
    }

    void markUsed(Instant now) {
        usedAt = now;
    }
}
