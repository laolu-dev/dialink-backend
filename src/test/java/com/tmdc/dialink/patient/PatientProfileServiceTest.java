package com.tmdc.dialink.patient;

import com.tmdc.dialink.appointment.AppointmentRepository;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.patient.PatientDtos.PatientProfileRequest;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Ownership lives in the service layer, independent of controller annotations and RLS (spec 7). */
class PatientProfileServiceTest {

    private final PatientProfileRepository profiles = mock(PatientProfileRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final PatientProfileService service = new PatientProfileService(profiles, users, appointments, Clock.systemUTC());

    private final PatientProfileRequest request = new PatientProfileRequest(null, "female", null, null);

    @Test
    void anotherPatientIsRejectedBeforeAnyLookup() {
        CurrentUser patientA = new CurrentUser(UUID.randomUUID(), Role.PATIENT);
        UUID patientB = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(patientA, patientB)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.put(patientA, patientB, request)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(users, profiles);
    }

    @Test
    void aProviderWithoutAnAppointmentWithThePatientGets404() {
        CurrentUser provider = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);
        UUID patient = UUID.randomUUID();
        when(appointments.hasCareRelationship(provider.id(), patient)).thenReturn(false);

        assertThatThrownBy(() -> service.get(provider, patient)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(users, profiles);
    }

    @Test
    void aTreatingProviderReadsTheProfileButNeverWritesIt() {
        CurrentUser provider = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);
        UUID patient = UUID.randomUUID();
        User account = mock(User.class);
        when(account.getRole()).thenReturn(Role.PATIENT);
        when(users.findByIdAndDeletedAtIsNull(patient)).thenReturn(Optional.of(account));
        when(appointments.hasCareRelationship(provider.id(), patient)).thenReturn(true);
        PatientProfile profile = PatientProfile.create(patient, java.time.Instant.now());
        when(profiles.findByUserId(patient)).thenReturn(Optional.of(profile));

        assertThat(service.get(provider, patient).userId()).isEqualTo(patient);
        assertThatThrownBy(() -> service.put(provider, patient, request)).isInstanceOf(ResourceNotFoundException.class);
        verify(profiles, never()).saveAndFlush(any());
    }

    @Test
    void adminCannotGiveANonPatientAccountAPatientProfile() {
        User providerAccount = mock(User.class);
        when(providerAccount.getRole()).thenReturn(Role.PROVIDER);
        UUID id = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(providerAccount));

        assertThatThrownBy(() -> service.put(new CurrentUser(UUID.randomUUID(), Role.ADMIN), id, request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(profiles, never()).saveAndFlush(any());
    }

    @Test
    void deletedPatientsHaveNoProfile() {
        UUID id = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(new CurrentUser(id, Role.PATIENT), id))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(profiles, never()).findByUserId(any());
    }
}
