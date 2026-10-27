package com.tmdc.dialink.provider;

import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleRequest;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleServiceTest {

    private final ProviderProfileRepository profiles = mock(ProviderProfileRepository.class);
    private final ProviderScheduleRepository schedules = mock(ProviderScheduleRepository.class);
    private final ScheduleService service = new ScheduleService(profiles, schedules, Clock.systemUTC());

    private final UUID ownerId = UUID.randomUUID();
    private final ProviderProfile profile = profile(ownerId);
    private final ScheduleRequest monday = new ScheduleRequest(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0), 30);

    @Test
    void anotherProviderIsRefusedBeforeTheRowIsLockedOrWritten() {
        when(profiles.findBookable(profile.getId())).thenReturn(Optional.of(profile));
        CurrentUser other = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);

        assertThatThrownBy(() -> service.create(other, profile.getId(), monday)).isInstanceOf(AccessDeniedException.class);
        verify(profiles, never()).findForUpdate(any());
        verify(schedules, never()).saveAndFlush(any());
    }

    @Test
    void nonAdminsCannotReachAProviderThatIsNotBookable() {
        when(profiles.findBookable(profile.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(new CurrentUser(ownerId, Role.PROVIDER), profile.getId(), monday))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void overlapIsCheckedUnderTheProviderLock() {
        when(profiles.findBookable(profile.getId())).thenReturn(Optional.of(profile));
        when(profiles.findForUpdate(profile.getId())).thenReturn(Optional.of(profile));
        when(schedules.overlaps(any(), any(Short.class), any(), any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.create(new CurrentUser(ownerId, Role.PROVIDER), profile.getId(), monday))
                .hasMessageContaining("409");
        verify(profiles).findForUpdate(profile.getId());
        verify(schedules, never()).saveAndFlush(any());
    }

    private static ProviderProfile profile(UUID userId) {
        ProviderProfile p = ProviderProfile.create(userId, Instant.now());
        p.replace("General practice", "LIC-1", null, 3, ZoneId.of("Africa/Lagos"), Instant.now());
        return p;
    }
}
