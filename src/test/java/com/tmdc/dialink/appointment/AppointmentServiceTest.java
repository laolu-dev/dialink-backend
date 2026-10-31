package com.tmdc.dialink.appointment;

import com.tmdc.dialink.appointment.AppointmentDtos.BookAppointmentRequest;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.provider.ProviderProfile;
import com.tmdc.dialink.provider.ProviderProfileRepository;
import com.tmdc.dialink.provider.ProviderSchedule;
import com.tmdc.dialink.provider.ProviderScheduleRepository;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import com.tmdc.dialink.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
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

class AppointmentServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-06T12:00:00Z");
    /** Monday 2030-01-07 10:00 UTC. */
    private static final Instant SLOT = Instant.parse("2030-01-07T10:00:00Z");

    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final AppointmentAuditRepository audits = mock(AppointmentAuditRepository.class);
    private final ProviderProfileRepository providers = mock(ProviderProfileRepository.class);
    private final ProviderScheduleRepository schedules = mock(ProviderScheduleRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final IdempotencyService idempotency = mock(IdempotencyService.class);
    private final AppointmentService service = new AppointmentService(appointments, audits, providers, schedules, users,
            idempotency, JsonMapper.builder().build(), mock(AppointmentNotifier.class), Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID providerId = UUID.randomUUID();
    private final CurrentUser patient = new CurrentUser(UUID.randomUUID(), Role.PATIENT);
    private final CurrentUser admin = new CurrentUser(UUID.randomUUID(), Role.ADMIN);

    @BeforeEach
    void bookableProvider() {
        ProviderProfile profile = mock(ProviderProfile.class);
        when(profile.getId()).thenReturn(providerId);
        when(profile.zone()).thenReturn(ZoneId.of("UTC"));
        when(providers.findBookable(providerId)).thenReturn(Optional.of(profile));
        ProviderSchedule monday = mock(ProviderSchedule.class);
        when(monday.day()).thenReturn(DayOfWeek.MONDAY);
        when(monday.getStartTime()).thenReturn(LocalTime.of(9, 0));
        when(monday.getEndTime()).thenReturn(LocalTime.of(17, 0));
        when(monday.getSlotMinutes()).thenReturn(30);
        when(schedules.findAllByProviderId(providerId)).thenReturn(List.of(monday));
        User account = mock(User.class);
        when(account.getRole()).thenReturn(Role.PATIENT);
        when(account.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(account.isEmailVerified()).thenReturn(true);
        when(users.findByIdAndDeletedAtIsNull(patient.id())).thenReturn(Optional.of(account));
    }

    @Test
    void aPatientBookingForSomeoneElseIsRefusedBeforeAnyLookup() {
        BookAppointmentRequest request = new BookAppointmentRequest(providerId, SLOT.atOffset(ZoneOffset.UTC), UUID.randomUUID(), null);

        assertThatThrownBy(() -> service.book(patient, request, "key")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(idempotency, appointments, audits);
    }

    @Test
    void anAdminMustNameThePatient() {
        assertThatThrownBy(() -> service.book(admin, request(SLOT), null))
                .isInstanceOfSatisfying(ProblemException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
    }

    @Test
    void theStartMustBeAfterNow() {
        assertThatThrownBy(() -> service.book(patient, request(NOW), null))
                .isInstanceOfSatisfying(ProblemException.class,
                        e -> assertThat(e.getBody().getType().toString()).endsWith("start-in-past"));
        verify(appointments, never()).saveAndFlush(any());
    }

    @Test
    void theExclusionConstraintBecomesSlotUnavailableAndNothingElseIsWritten() {
        when(appointments.saveAndFlush(any())).thenThrow(
                new DataIntegrityViolationException("insert", new SQLException("conflicting key value", "23P01")));

        assertThatThrownBy(() -> service.book(patient, request(SLOT), "retry-key"))
                .isInstanceOfSatisfying(ProblemException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getBody().getType().toString()).endsWith("slot-unavailable");
                });
        verify(audits, never()).save(any());
        verify(idempotency, never()).complete(any(), any(), any(), any(Integer.class), any());
    }

    @Test
    void thePatientOverlapConstraintGetsItsOwnProblemType() {
        when(appointments.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("insert", new SQLException(
                "ERROR: conflicting key value violates exclusion constraint \"no_patient_overlap\"", "23P01")));

        assertThatThrownBy(() -> service.book(patient, request(SLOT), null))
                .isInstanceOfSatisfying(ProblemException.class,
                        e -> assertThat(e.getBody().getType().toString()).endsWith("patient-overlap"));
    }

    @Test
    void otherIntegrityErrorsAreNotDisguisedAsAConflict() {
        DataIntegrityViolationException fk = new DataIntegrityViolationException("insert", new SQLException("fk", "23503"));
        when(appointments.saveAndFlush(any())).thenThrow(fk);

        assertThatThrownBy(() -> service.book(patient, request(SLOT), null)).isSameAs(fk);
    }

    @Test
    void aForbiddenTransitionIs409AndLeavesNoAuditRow() {
        Appointment cancelled = appointmentOf(patient.id());
        cancelled.moveTo(AppointmentStatus.CANCELLED, NOW);
        when(appointments.findForUpdate(cancelled.getId())).thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> service.cancel(patient, cancelled.getId()))
                .isInstanceOfSatisfying(ProblemException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(audits, never()).save(any());
    }

    @Test
    void someoneElsesAppointmentIsNotFoundAndProvidersNeverDelete() {
        Appointment others = appointmentOf(UUID.randomUUID());
        when(appointments.findForUpdate(others.getId())).thenReturn(Optional.of(others));
        assertThatThrownBy(() -> service.delete(patient, others.getId())).isInstanceOf(ResourceNotFoundException.class);

        CurrentUser provider = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);
        ProviderProfile profile = mock(ProviderProfile.class);
        when(profile.isOwnedBy(provider.id())).thenReturn(true);
        when(providers.findById(providerId)).thenReturn(Optional.of(profile));
        assertThatThrownBy(() -> service.delete(provider, others.getId())).isInstanceOf(AccessDeniedException.class);
        verify(audits, never()).save(any());
    }

    private BookAppointmentRequest request(Instant start) {
        return new BookAppointmentRequest(providerId, start.atOffset(ZoneOffset.UTC), null, "reason");
    }

    private Appointment appointmentOf(UUID patientId) {
        return Appointment.request(patientId, providerId, SLOT, SLOT.plus(30, ChronoUnit.MINUTES), null, NOW);
    }
}
