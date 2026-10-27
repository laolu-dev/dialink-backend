package com.tmdc.dialink.provider;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tmdc.dialink.user.User;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class ProviderDtos {

    private ProviderDtos() {
    }

    /** Admin only: attaches a profile to an existing PROVIDER account. */
    public record CreateProviderRequest(
            @NotNull UUID userId,
            @NotBlank @Size(max = 100) String specialty,
            @NotBlank @Size(max = 64) String licenseNumber,
            @Size(max = 32) String npiNumber,
            @Min(0) @Max(80) Integer yearsExperience,
            @NotBlank @Size(max = 64) @Schema(description = "IANA time zone the schedule is in", example = "Africa/Lagos")
            String timeZone
    ) {
    }

    /** Admin only: full replacement of the profile's details. */
    public record UpdateProviderRequest(
            @NotBlank @Size(max = 100) String specialty,
            @NotBlank @Size(max = 64) String licenseNumber,
            @Size(max = 32) String npiNumber,
            @Min(0) @Max(80) Integer yearsExperience,
            @NotBlank @Size(max = 64) @Schema(example = "Africa/Lagos") String timeZone
    ) {
    }

    /**
     * A provider as the caller may see them. {@code userId}, {@code licenseNumber} and
     * {@code npiNumber} are only filled in for admins and the provider themselves.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProviderResponse(
            UUID id,
            String firstName,
            String lastName,
            String specialty,
            Integer yearsExperience,
            String timeZone,
            @Schema(description = "Admin or the provider themselves only") UUID userId,
            @Schema(description = "Admin or the provider themselves only") String licenseNumber,
            @Schema(description = "Admin or the provider themselves only") String npiNumber
    ) {
        static ProviderResponse of(ProviderProfile p, User user, boolean privileged) {
            return new ProviderResponse(p.getId(), user == null ? null : user.getFirstName(),
                    user == null ? null : user.getLastName(), p.getSpecialty(), p.getYearsExperience(), p.getTimeZone(),
                    privileged ? p.getUserId() : null,
                    privileged ? p.getLicenseNumber() : null,
                    privileged ? p.getNpiNumber() : null);
        }
    }
}
