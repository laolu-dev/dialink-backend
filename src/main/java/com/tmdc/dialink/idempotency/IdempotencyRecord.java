package com.tmdc.dialink.idempotency;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

/** The outcome of a request made with an {@code Idempotency-Key}, kept for 24 hours. */
@Entity
@Table(name = "idempotency_keys")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class IdempotencyRecord {

    @EmbeddedId
    private Key id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "response_status", nullable = false)
    private int responseStatus;

    /** Never PHI: callers store a reference (such as an id) and re-read the resource on replay. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_body", nullable = false)
    private String responseBody;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    static IdempotencyRecord of(UUID userId, String key, String requestHash, int status, String body, Instant now) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.id = new Key(userId, key);
        record.requestHash = requestHash;
        record.responseStatus = status;
        record.responseBody = body;
        record.createdAt = now;
        return record;
    }

    @Embeddable
    record Key(@Column(name = "user_id") UUID userId, @Column(name = "key", length = 128) String key) implements Serializable {
    }
}
