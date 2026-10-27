package com.tmdc.dialink.patient;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Patient profile payloads. They carry PHI, so toString is masked on both. */
public final class PatientDtos {

    private PatientDtos() {
    }

    @Schema(description = "Full replacement of the profile; omitted fields are cleared.")
    public record PatientProfileRequest(
            @Past LocalDate dateOfBirth,
            @Size(max = 32) String gender,
            @Size(max = 500) String address,
            @Valid EmergencyContact emergencyContact
    ) {
        @Override
        public String toString() {
            return "PatientProfileRequest[***]";
        }
    }

    public record PatientProfileResponse(
            UUID userId,
            LocalDate dateOfBirth,
            String gender,
            String address,
            EmergencyContact emergencyContact,
            Instant updatedAt
    ) {
        static PatientProfileResponse of(PatientProfile profile) {
            return new PatientProfileResponse(profile.getUserId(), profile.getDateOfBirth(), profile.getGender(),
                    profile.getAddress(), profile.getEmergencyContact(), profile.getUpdatedAt());
        }

        @Override
        public String toString() {
            return "PatientProfileResponse[userId=" + userId + ", ***]";
        }
    }

    /** Service result: the profile, and whether this call created it (201) or replaced it (200). */
    public record Saved(PatientProfileResponse profile, boolean created) {
    }
}
