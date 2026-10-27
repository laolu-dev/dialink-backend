package com.tmdc.dialink.patient;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.crypto.EncryptedLocalDateConverter;
import com.tmdc.dialink.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A patient's demographic details. Date of birth, address and emergency contact are PHI and
 * are encrypted by their converters before reaching the database (spec 5.3). No toString,
 * so PHI cannot leak into logs.
 */
@Entity
@Table(name = "patient_profiles")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PatientProfile {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Convert(converter = EncryptedLocalDateConverter.class)
    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(length = 32)
    private String gender;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "address_encrypted")
    private String address;

    @Convert(converter = EncryptedEmergencyContactConverter.class)
    @Column(name = "emergency_contact")
    private EmergencyContact emergencyContact;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    static PatientProfile create(UUID userId, Instant now) {
        PatientProfile profile = new PatientProfile();
        profile.id = Ids.newId();
        profile.userId = userId;
        profile.createdAt = now;
        profile.updatedAt = now;
        return profile;
    }

    /** Full replacement (PUT): omitted fields are cleared. */
    void replace(LocalDate dateOfBirth, String gender, String address, EmergencyContact emergencyContact, Instant now) {
        this.dateOfBirth = dateOfBirth;
        this.gender = gender;
        this.address = address;
        this.emergencyContact = emergencyContact;
        this.updatedAt = now;
    }
}
