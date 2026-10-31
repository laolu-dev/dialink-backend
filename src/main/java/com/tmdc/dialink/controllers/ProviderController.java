package com.tmdc.dialink.controllers;

import com.tmdc.dialink.appointment.AppointmentDtos.SlotResponse;
import com.tmdc.dialink.appointment.AvailabilityService;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.provider.ProviderDtos.CreateProviderRequest;
import com.tmdc.dialink.provider.ProviderDtos.ProviderResponse;
import com.tmdc.dialink.provider.ProviderDtos.UpdateProviderRequest;
import com.tmdc.dialink.provider.ProviderService;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleRequest;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleResponse;
import com.tmdc.dialink.provider.ScheduleService;
import com.tmdc.dialink.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/providers")
@Tag(name = "Providers and schedules")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
public class ProviderController {

    private final ProviderService providers;
    private final ScheduleService schedules;
    private final AvailabilityService availability;

    public ProviderController(ProviderService providers, ScheduleService schedules, AvailabilityService availability) {
        this.providers = providers;
        this.schedules = schedules;
        this.availability = availability;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List or search bookable providers", description = "Any signed-in user. Optional filters, each matching anywhere and ignoring case: specialty, and name (first or last name). License, NPI and account id are only shown to admins and the provider themselves.")
    @ApiResponse(responseCode = "200", description = "A page of providers")
    @ApiResponse(responseCode = "400", description = "Invalid page or size, or a filter over 100 characters", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<ProviderResponse> list(@AuthenticationPrincipal Jwt jwt,
                                               @RequestParam(required = false) @Size(max = 100) String specialty,
                                               @RequestParam(required = false) @Size(max = 100) String name,
                                               @RequestParam(defaultValue = "0") @Min(0) int page,
                                               @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return providers.list(CurrentUser.from(jwt), specialty, name, page, size);
    }

    @GetMapping("/specialties")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Specialties of bookable providers", description = "Any signed-in user. Distinct values, sorted, for a filter list.")
    @ApiResponse(responseCode = "200", description = "The specialties")
    public List<String> specialties() {
        return providers.specialties();
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get a provider", description = "Any signed-in user. Providers whose account is suspended or deleted are only visible to admins.")
    @ApiResponse(responseCode = "200", description = "The provider")
    @ApiResponse(responseCode = "404", description = "No such bookable provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ProviderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return providers.get(CurrentUser.from(jwt), id);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Create a provider profile (admin only)", description = "Attaches a profile to an existing PROVIDER account (create the account with POST /api/v1/users first).")
    @ApiResponse(responseCode = "201", description = "Profile created")
    @ApiResponse(responseCode = "400", description = "Validation failed or unknown time zone", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Account already has a profile, or license/NPI already registered", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "userId is not a PROVIDER account", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ProviderResponse> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateProviderRequest request) {
        ProviderResponse created = providers.create(CurrentUser.from(jwt), request);
        return ResponseEntity.created(URI.create("/api/v1/providers/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Replace a provider profile (admin only)")
    @ApiResponse(responseCode = "200", description = "Profile replaced")
    @ApiResponse(responseCode = "400", description = "Validation failed or unknown time zone", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "License/NPI already registered", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ProviderResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody UpdateProviderRequest request) {
        return providers.update(CurrentUser.from(jwt), id, request);
    }

    @GetMapping("/{id}/schedules")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List a provider's weekly availability", description = "Any signed-in user. Times are in the provider's timeZone.")
    @ApiResponse(responseCode = "200", description = "A page of windows, Sunday to Saturday, then by start time")
    @ApiResponse(responseCode = "404", description = "No such bookable provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<ScheduleResponse> listSchedules(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return schedules.list(CurrentUser.from(jwt), id, page, size);
    }

    @GetMapping("/{id}/availability")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List a provider's free slots", description = "Any signed-in user. Slots from the schedule that can be booked now: "
            + "at least 2 hours and at most 90 days ahead, and not taken. from and to are dates in the provider's timeZone, both included "
            + "(default: today there), at most 31 days. Earliest first.")
    @ApiResponse(responseCode = "200", description = "A page of free slots")
    @ApiResponse(responseCode = "400", description = "Invalid range, page or size", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such bookable provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<SlotResponse> availability(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                   @RequestParam(required = false) LocalDate from,
                                                   @RequestParam(required = false) LocalDate to,
                                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                                   @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return availability.freeSlots(CurrentUser.from(jwt), id, from, to, page, size);
    }

    @PostMapping("/{id}/schedules")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Add an availability window", description = "The provider themselves or an admin.")
    @ApiResponse(responseCode = "201", description = "Window added")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not this provider or an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such provider", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Overlaps another window on the same day", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ScheduleResponse> createSchedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                           @Valid @RequestBody ScheduleRequest request) {
        ScheduleResponse created = schedules.create(CurrentUser.from(jwt), id, request);
        return ResponseEntity.created(URI.create("/api/v1/providers/" + id + "/schedules/" + created.id())).body(created);
    }

    @PutMapping("/{id}/schedules/{scheduleId}")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Replace an availability window", description = "The provider themselves or an admin.")
    @ApiResponse(responseCode = "200", description = "Window replaced")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not this provider or an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such provider or window", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Overlaps another window on the same day", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ScheduleResponse updateSchedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID scheduleId,
                                           @Valid @RequestBody ScheduleRequest request) {
        return schedules.update(CurrentUser.from(jwt), id, scheduleId, request);
    }

    @DeleteMapping("/{id}/schedules/{scheduleId}")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Remove an availability window", description = "The provider themselves or an admin. Existing appointments are not affected.")
    @ApiResponse(responseCode = "204", description = "Window removed")
    @ApiResponse(responseCode = "403", description = "Not this provider or an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such provider or window", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> deleteSchedule(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID scheduleId) {
        schedules.delete(CurrentUser.from(jwt), id, scheduleId);
        return ResponseEntity.noContent().build();
    }
}
