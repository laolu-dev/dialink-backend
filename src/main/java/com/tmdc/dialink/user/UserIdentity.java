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

/** A Google account linked to a Dialink account (V17). One per account and provider. */
@Entity
@Table(name = "user_identities")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserIdentity {

    public enum Provider { GOOGLE }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private Provider provider;

    /** The provider's stable account id ({@code sub}), never the email. */
    @Column(nullable = false, length = 255, updatable = false)
    private String subject;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt;

    public static UserIdentity link(UUID userId, Provider provider, String subject, Instant now) {
        UserIdentity identity = new UserIdentity();
        identity.id = Ids.newId();
        identity.userId = userId;
        identity.provider = provider;
        identity.subject = subject;
        identity.createdAt = now;
        identity.lastUsedAt = now;
        return identity;
    }

    public void markUsed(Instant now) {
        this.lastUsedAt = now;
    }
}
