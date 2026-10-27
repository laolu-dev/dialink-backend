package com.tmdc.dialink.patient;

import com.tmdc.dialink.appointment.AppointmentRepository;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.patient.PatientDtos.PatientProfileRequest;
import com.tmdc.dialink.patient.PatientDtos.PatientProfileResponse;
import com.tmdc.dialink.patient.PatientDtos.Saved;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Patient profiles: readable and writable by the patient themselves and by admins. A provider
 * may read (never write) the profile of a patient who has an appointment with them that is
 * not cancelled or deleted (OPEN_QUESTIONS #21). Anyone else gets the same 404 as for a user
 * that does not exist (spec 7).
 */
@Service
public class PatientProfileService {

    private final PatientProfileRepository profiles;
    private final UserRepository users;
    private final AppointmentRepository appointments;
    private final Clock clock;

    public PatientProfileService(PatientProfileRepository profiles, UserRepository users,
                                 AppointmentRepository appointments, Clock clock) {
        this.profiles = profiles;
        this.users = users;
        this.appointments = appointments;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PatientProfileResponse get(CurrentUser caller, UUID userId) {
        if (caller.role() == Role.PROVIDER && appointments.hasCareRelationship(caller.id(), userId)) {
            requirePatient(userId);
        } else {
            requireVisiblePatient(caller, userId);
        }
        return profiles.findByUserId(userId)
                .map(PatientProfileResponse::of)
                .orElseThrow(ResourceNotFoundException::new);
    }

    @Transactional
    public Saved put(CurrentUser caller, UUID userId, PatientProfileRequest request) {
        requireVisiblePatient(caller, userId);
        Instant now = clock.instant();
        PatientProfile existing = profiles.findByUserId(userId).orElse(null);
        PatientProfile profile = existing != null ? existing : PatientProfile.create(userId, now);
        profile.replace(request.dateOfBirth(), request.gender(), request.address(), request.emergencyContact(), now);
        try {
            profile = profiles.saveAndFlush(profile);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent first PUT for the same patient (patient_profiles.user_id is unique).
            throw ProblemException.conflict("concurrent-update", "Concurrent update",
                    "The profile was changed by another request. Retry.");
        }
        return new Saved(PatientProfileResponse.of(profile), existing == null);
    }

    /** Ownership before any lookup, so another patient's id costs and looks the same as an unknown id. */
    private void requireVisiblePatient(CurrentUser caller, UUID userId) {
        if (!caller.canActOn(userId)) {
            throw new ResourceNotFoundException();
        }
        requirePatient(userId);
    }

    private void requirePatient(UUID userId) {
        users.findByIdAndDeletedAtIsNull(userId)
                .filter(user -> user.getRole() == Role.PATIENT)
                .orElseThrow(ResourceNotFoundException::new);
    }
}
