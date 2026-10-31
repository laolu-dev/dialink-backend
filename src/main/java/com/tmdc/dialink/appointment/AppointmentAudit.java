package com.tmdc.dialink.appointment;

import com.tmdc.dialink.common.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.tmdc.dialink.web.RequestOrigin;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.net.InetAddress;
import java.time.Instant;
import java.util.UUID;

/**
 * One row per status change (spec 8). Append-only: the app role has INSERT and SELECT only,
 * and a trigger rejects UPDATE, DELETE and TRUNCATE for everyone (V2/V3).
 */
@Entity
@Immutable
@Table(name = "appointment_audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AppointmentAudit {

    @Id
    private UUID id;

    @Column(name = "appointment_id", nullable = false)
    private UUID appointmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "old_status", length = 16)
    private AppointmentStatus oldStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 16)
    private AppointmentStatus newStatus;

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "ip_address")
    private InetAddress ipAddress;

    static AppointmentAudit of(UUID appointmentId, AppointmentStatus oldStatus, AppointmentStatus newStatus,
                               UUID changedBy, Instant changedAt, RequestOrigin origin) {
        AppointmentAudit audit = new AppointmentAudit();
        audit.id = Ids.newId();
        audit.appointmentId = appointmentId;
        audit.oldStatus = oldStatus;
        audit.newStatus = newStatus;
        audit.changedBy = changedBy;
        audit.changedAt = changedAt;
        audit.requestId = origin.requestId();
        audit.ipAddress = origin.ipAddress();
        return audit;
    }
}
