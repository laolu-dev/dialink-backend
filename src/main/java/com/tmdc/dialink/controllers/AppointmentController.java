package com.tmdc.dialink.controllers;

import com.tmdc.dialink.appointment.AppointmentDtos.AppointmentResponse;
import com.tmdc.dialink.appointment.AppointmentDtos.AuditEntry;
import com.tmdc.dialink.appointment.AppointmentDtos.BookAppointmentRequest;
import com.tmdc.dialink.appointment.AppointmentDtos.Booked;
import com.tmdc.dialink.appointment.AppointmentDtos.RescheduleRequest;
import com.tmdc.dialink.appointment.AppointmentService;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/appointments")
@Tag(name = "Appointments")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
public class AppointmentController {

    /** Set on a response that replays an earlier request with the same Idempotency-Key. */
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final AppointmentService appointments;

    public AppointmentController(AppointmentService appointments) {
        this.appointments = appointments;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    @Operation(summary = "Book an appointment", description = "Patients book for themselves; admins book for the patient named in patientId. "
            + "The slot must be on the provider's schedule grid, in the provider's time zone. Send an Idempotency-Key to make retries safe: "
            + "the same key and body within 24 hours returns the original appointment (with Idempotent-Replayed: true) instead of booking again.")
    @ApiResponse(responseCode = "201", description = "Booked, status REQUESTED")
    @ApiResponse(responseCode = "400", description = "Validation failed or malformed Idempotency-Key", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "A provider, or a patient booking for someone else", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Slot already taken (slot-unavailable)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Patient already has an appointment then (patient-overlap), or a booking limit is reached", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "Start in the past, under 2 hours away (too-soon), over 90 days ahead (too-far-ahead), not a slot in the schedule, unknown provider or patient, or Idempotency-Key reused for a different request", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<AppointmentResponse> book(@AuthenticationPrincipal Jwt jwt,
                                                    @Parameter(description = "Client-generated key, 1 to 128 printable ASCII characters, e.g. a UUID")
                                                    @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
                                                    @Valid @RequestBody BookAppointmentRequest request) {
        Booked booked = appointments.book(CurrentUser.from(jwt), request, idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.created(URI.create("/api/v1/appointments/" + booked.appointment().id()));
        if (booked.replayed()) {
            response.header(REPLAYED_HEADER, "true");
        }
        return response.body(booked.appointment());
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List all appointments (admin only)", description = "Latest start time first. Deleted appointments are not listed.")
    @ApiResponse(responseCode = "200", description = "A page of appointments")
    @ApiResponse(responseCode = "400", description = "Invalid page or size", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<AppointmentResponse> list(@RequestParam(defaultValue = "0") @Min(0) int page,
                                                  @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return appointments.listAll(page, size);
    }

    @GetMapping("/user/{userId}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List a user's appointments", description = "For a patient account, the appointments they booked; for a provider account, the appointments with them. "
            + "Patients and providers may only list their own; admins anyone's. Latest start time first.")
    @ApiResponse(responseCode = "200", description = "A page of appointments")
    @ApiResponse(responseCode = "400", description = "Invalid page or size", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user, or not the caller", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<AppointmentResponse> listForUser(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
                                                         @RequestParam(defaultValue = "0") @Min(0) int page,
                                                         @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return appointments.listForUser(CurrentUser.from(jwt), userId, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get an appointment", description = "Its patient, its provider, or an admin.")
    @ApiResponse(responseCode = "200", description = "The appointment")
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public AppointmentResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.get(CurrentUser.from(jwt), id);
    }

    @GetMapping("/{id}/audit")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "An appointment's audit trail (admin only)", description = "Every status change, oldest first: old and new status, who, when, request id and client IP. Includes deleted appointments.")
    @ApiResponse(responseCode = "200", description = "The audit trail")
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public List<AuditEntry> audit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.auditTrail(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}/confirm")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Confirm an appointment", description = "The appointment's provider or an admin. REQUESTED -> CONFIRMED.")
    @ApiResponse(responseCode = "200", description = "Confirmed")
    @ApiResponse(responseCode = "403", description = "A patient", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Not REQUESTED (invalid-transition)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public AppointmentResponse confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.confirm(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}/cancel")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Cancel an appointment", description = "Its patient, its provider, or an admin. REQUESTED or CONFIRMED -> CANCELLED; frees the slot.")
    @ApiResponse(responseCode = "200", description = "Cancelled")
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Already cancelled, completed or no-show (invalid-transition)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public AppointmentResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.cancel(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Mark an appointment completed", description = "The appointment's provider or an admin, once it has started. CONFIRMED -> COMPLETED.")
    @ApiResponse(responseCode = "200", description = "Completed")
    @ApiResponse(responseCode = "403", description = "A patient", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Not CONFIRMED (invalid-transition) or not started yet (not-started)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public AppointmentResponse complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.complete(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}/no-show")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Mark an appointment as a no-show", description = "The appointment's provider or an admin, once it has started. CONFIRMED -> NO_SHOW.")
    @ApiResponse(responseCode = "200", description = "Marked as a no-show")
    @ApiResponse(responseCode = "403", description = "A patient", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Not CONFIRMED (invalid-transition) or not started yet (not-started)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public AppointmentResponse markNoShow(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return appointments.markNoShow(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}/reschedule")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    @Operation(summary = "Reschedule an appointment", description = "Its patient or an admin, before it starts. Cancels this appointment and books the new slot "
            + "with the same provider in one step: if the new slot is not available nothing changes. The new appointment is REQUESTED (the provider confirms again) "
            + "and its rescheduledFrom is this appointment's id. Same rules and limits as booking; this appointment does not count against the limits.")
    @ApiResponse(responseCode = "201", description = "Rescheduled; the body and Location are the new appointment")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "A provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "New slot taken, patient busy then, limit reached, not active (invalid-transition) or already started", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "New start too soon, too far ahead, not on the schedule, or unchanged", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<AppointmentResponse> reschedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                          @Valid @RequestBody RescheduleRequest request) {
        AppointmentResponse replacement = appointments.reschedule(CurrentUser.from(jwt), id, request);
        return ResponseEntity.created(URI.create("/api/v1/appointments/" + replacement.id())).body(replacement);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    @Operation(summary = "Delete an appointment", description = "Soft delete: the record is kept, hidden from every list, and cancelled if still active. "
            + "Patients may delete their own only while REQUESTED; admins any.")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @ApiResponse(responseCode = "403", description = "A provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such appointment, or not the caller's", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "A patient deleting an appointment that is no longer REQUESTED (not-deletable)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        appointments.delete(CurrentUser.from(jwt), id);
        return ResponseEntity.noContent().build();
    }
}
