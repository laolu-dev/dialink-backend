package com.tmdc.dialink.controllers;

import com.tmdc.dialink.patient.PatientDtos.PatientProfileRequest;
import com.tmdc.dialink.patient.PatientDtos.PatientProfileResponse;
import com.tmdc.dialink.patient.PatientDtos.Saved;
import com.tmdc.dialink.patient.PatientProfileService;
import com.tmdc.dialink.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/{userId}/patient-profile")
@Tag(name = "Patient profiles")
@SecurityRequirement(name = "bearerAuth")
public class PatientProfileController {

    private final PatientProfileService service;

    public PatientProfileController(PatientProfileService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    @Operation(summary = "Get a patient's profile", description = "The patient themselves or an admin. Date of birth, address and emergency contact are encrypted at rest.")
    @ApiResponse(responseCode = "200", description = "The profile")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Providers have no access to patient profiles yet", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such patient or profile, or not yours to see", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PatientProfileResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        return service.get(CurrentUser.from(jwt), userId);
    }

    @PutMapping
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    @Operation(summary = "Create or replace a patient's profile", description = "The patient themselves or an admin. Full replacement: omitted fields are cleared. 201 on first creation, 200 afterwards.")
    @ApiResponse(responseCode = "200", description = "Profile replaced")
    @ApiResponse(responseCode = "201", description = "Profile created")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Providers cannot write patient profiles", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such patient, or not yours", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PatientProfileResponse> put(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
                                                      @Valid @RequestBody PatientProfileRequest request) {
        Saved saved = service.put(CurrentUser.from(jwt), userId, request);
        if (saved.created()) {
            return ResponseEntity.created(URI.create("/api/v1/users/" + userId + "/patient-profile")).body(saved.profile());
        }
        return ResponseEntity.ok(saved.profile());
    }
}
