package com.tmdc.dialink.patient;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Stored encrypted as JSON in {@code patient_profiles.emergency_contact}. PHI: masked toString. */
@Schema(description = "Emergency contact (stored encrypted)")
public record EmergencyContact(
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Pattern(regexp = "^\\+[1-9]\\d{6,14}$", message = "must be E.164, e.g. +2348012345678") String phone,
        @Size(max = 64) String relationship
) {
    @Override
    public String toString() {
        return "EmergencyContact[***]";
    }
}
