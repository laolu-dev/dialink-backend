package com.tmdc.dialink.appointment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Appointment payloads. The reason is PHI, so toString is masked wherever it appears. */
public final class AppointmentDtos {

    /** One status change of an appointment, for admins (append-only appointment_audit_log). */
    public record AuditEntry(AppointmentStatus oldStatus, AppointmentStatus newStatus, UUID changedBy,
                             Instant changedAt, String requestId, String ipAddress) {
    }

    private AppointmentDtos() {
    }

    @Schema(description = "Book a slot. The end time follows from the provider's schedule.")
    public record BookAppointmentRequest(
            @NotNull UUID providerId,
            @Schema(description = "Start of the slot, ISO-8601 with an offset, e.g. 2026-11-02T09:30:00+01:00. Must be on the provider's slot grid.")
            @NotNull OffsetDateTime startTime,
            @Schema(description = "Admins only, and required for them: the patient to book for. Patients book for themselves and may omit it.")
            UUID patientId,
            @Schema(description = "Why the patient is booking. Encrypted at rest.")
            @Size(max = 1000) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String reason
    ) {
        @Override
        public String toString() {
            return "BookAppointmentRequest[providerId=" + providerId + ", startTime=" + startTime + ", ***]";
        }
    }

    @Schema(description = "Move to another free slot with the same provider.")
    public record RescheduleRequest(
            @Schema(description = "New start, ISO-8601 with an offset. Same rules as booking.")
            @NotNull OffsetDateTime startTime
    ) {
    }

    public record SlotResponse(Instant startTime, Instant endTime) {
    }

    public record PatientSummary(UUID id, String firstName, String lastName) {
    }

    @Schema(description = "id is the provider profile id, as in /api/v1/providers/{id}.")
    public record ProviderSummary(UUID id, String firstName, String lastName, String specialty) {
    }

    public record AppointmentResponse(
            UUID id,
            PatientSummary patient,
            ProviderSummary provider,
            Instant startTime,
            Instant endTime,
            AppointmentStatus status,
            String reason,
            @Schema(description = "The appointment this one replaced, if it was rescheduled")
            UUID rescheduledFrom,
            Instant createdAt,
            Instant updatedAt
    ) {
        @Override
        public String toString() {
            return "AppointmentResponse[id=" + id + ", status=" + status + ", ***]";
        }
    }

    /** Service result for a booking: the appointment, and whether it is a replay of an earlier identical request. */
    public record Booked(AppointmentResponse appointment, boolean replayed) {
    }
}
