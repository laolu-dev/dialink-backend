package com.tmdc.dialink.user;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.web.RequestOrigin;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.net.InetAddress;
import java.time.Instant;
import java.util.UUID;

/** One row per account status change by an admin. Append-only (V16): insert and read only. */
@Entity
@Immutable
@Table(name = "account_status_audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountStatusAudit {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "old_status", nullable = false, length = 16)
    private UserStatus oldStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 16)
    private UserStatus newStatus;

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "ip_address")
    private InetAddress ipAddress;

    public static AccountStatusAudit of(UUID userId, UserStatus oldStatus, UserStatus newStatus, UUID changedBy, Instant now,
                                 RequestOrigin origin) {
        AccountStatusAudit audit = new AccountStatusAudit();
        audit.id = Ids.newId();
        audit.userId = userId;
        audit.oldStatus = oldStatus;
        audit.newStatus = newStatus;
        audit.changedBy = changedBy;
        audit.changedAt = now;
        audit.requestId = origin.requestId();
        audit.ipAddress = origin.ipAddress();
        return audit;
    }
}
