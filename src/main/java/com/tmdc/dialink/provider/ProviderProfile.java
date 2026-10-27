package com.tmdc.dialink.provider;

import com.tmdc.dialink.common.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

/** A provider's professional details. License and NPI are credentials, set by admins only. */
@Entity
@Table(name = "provider_profiles")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProviderProfile {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 100)
    private String specialty;

    @Column(name = "license_number", nullable = false, length = 64)
    private String licenseNumber;

    @Column(name = "npi_number", length = 32)
    private String npiNumber;

    @Column(name = "years_experience")
    private Integer yearsExperience;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    static ProviderProfile create(UUID userId, Instant now) {
        ProviderProfile profile = new ProviderProfile();
        profile.id = Ids.newId();
        profile.userId = userId;
        profile.createdAt = now;
        return profile;
    }

    void replace(String specialty, String licenseNumber, String npiNumber, Integer yearsExperience,
                 ZoneId timeZone, Instant now) {
        this.specialty = specialty;
        this.licenseNumber = licenseNumber;
        this.npiNumber = npiNumber;
        this.yearsExperience = yearsExperience;
        this.timeZone = timeZone.getId();
        this.updatedAt = now;
    }

    public ZoneId zone() {
        return ZoneId.of(timeZone);
    }

    public boolean isOwnedBy(UUID userId) {
        return this.userId.equals(userId);
    }
}
