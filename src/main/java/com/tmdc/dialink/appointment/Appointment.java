package com.tmdc.dialink.appointment;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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
 * A booked slot. The reason is PHI and encrypted by its converter (spec 5.3). Status only
 * changes through {@link #moveTo}, which enforces the state machine; the caller writes the
 * audit row in the same transaction. No toString, so the reason cannot leak into logs.
 */
@Entity
@Table(name = "appointments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Appointment {

    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "provider_id", nullable = false, updatable = false)
    private UUID providerId;

    @Column(name = "start_time", nullable = false, updatable = false)
    private Instant startTime;

    @Column(name = "end_time", nullable = false, updatable = false)
    private Instant endTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AppointmentStatus status;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "reason", updatable = false)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** When the patient was reminded (or confirmed close enough to the start not to need it). */
    @Column(name = "reminder_sent_at")
    private Instant reminderSentAt;

    /** The appointment this one replaced when it was rescheduled, or null. */
    @Column(name = "rescheduled_from", updatable = false)
    private UUID rescheduledFrom;

    static Appointment request(UUID patientId, UUID providerId, Instant start, Instant end, String reason, Instant now) {
        return request(patientId, providerId, start, end, reason, null, now);
    }

    static Appointment request(UUID patientId, UUID providerId, Instant start, Instant end, String reason,
                               UUID rescheduledFrom, Instant now) {
        Appointment appointment = new Appointment();
        appointment.rescheduledFrom = rescheduledFrom;
        appointment.id = Ids.newId();
        appointment.patientId = patientId;
        appointment.providerId = providerId;
        appointment.startTime = start;
        appointment.endTime = end;
        appointment.status = AppointmentStatus.REQUESTED;
        appointment.reason = reason;
        appointment.createdAt = now;
        appointment.updatedAt = now;
        return appointment;
    }

    /** Returns the previous status. Throws {@link IllegalStateException} for a transition the state machine forbids. */
    AppointmentStatus moveTo(AppointmentStatus next, Instant now) {
        if (!status.canBecome(next)) {
            throw new IllegalStateException(status + " -> " + next);
        }
        AppointmentStatus previous = status;
        status = next;
        updatedAt = now;
        return previous;
    }

    void markReminded(Instant now) {
        reminderSentAt = now;
    }

    void softDelete(Instant now) {
        deletedAt = now;
        updatedAt = now;
    }

    boolean hasStarted(Instant now) {
        return !now.isBefore(startTime);
    }
}
