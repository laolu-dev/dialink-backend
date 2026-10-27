package com.tmdc.dialink.provider;

import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleRequest;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleResponse;
import com.tmdc.dialink.security.CurrentUser;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/**
 * Weekly availability. Anyone signed in may read a bookable provider's schedule; only that
 * provider or an admin may change it. Since the provider is publicly listed, a write by
 * someone else is a 403, not a 404: there is no existence to hide.
 */
@Service
public class ScheduleService {

    private final ProviderProfileRepository profiles;
    private final ProviderScheduleRepository schedules;
    private final Clock clock;

    public ScheduleService(ProviderProfileRepository profiles, ProviderScheduleRepository schedules, Clock clock) {
        this.profiles = profiles;
        this.schedules = schedules;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<ScheduleResponse> list(CurrentUser caller, UUID providerId, int page, int size) {
        visible(caller, providerId);
        PageRequest request = PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE),
                Sort.by("dayOfWeek", "startTime", "id"));
        return PageResponse.of(schedules.findAllByProviderId(providerId, request), ScheduleResponse::of);
    }

    @Transactional
    public ScheduleResponse create(CurrentUser caller, UUID providerId, ScheduleRequest request) {
        lockForChange(caller, providerId);
        ProviderSchedule schedule = ProviderSchedule.create(providerId, clock.instant());
        return save(schedule, request);
    }

    @Transactional
    public ScheduleResponse update(CurrentUser caller, UUID providerId, UUID scheduleId, ScheduleRequest request) {
        lockForChange(caller, providerId);
        ProviderSchedule schedule = schedules.findByIdAndProviderId(scheduleId, providerId)
                .orElseThrow(ResourceNotFoundException::new);
        return save(schedule, request);
    }

    /** Windows are availability, not records of care: removing one is a real delete. Booked appointments are unaffected. */
    @Transactional
    public void delete(CurrentUser caller, UUID providerId, UUID scheduleId) {
        lockForChange(caller, providerId);
        ProviderSchedule schedule = schedules.findByIdAndProviderId(scheduleId, providerId)
                .orElseThrow(ResourceNotFoundException::new);
        schedules.delete(schedule);
    }

    private ScheduleResponse save(ProviderSchedule schedule, ScheduleRequest request) {
        // Excluding its own id lets an update keep its window; a new window is not in the table yet.
        if (schedules.overlaps(schedule.getProviderId(), ProviderSchedule.toColumn(request.dayOfWeek()),
                request.startTime(), request.endTime(), schedule.getId())) {
            throw ProblemException.conflict("schedule-overlap", "Schedule overlap",
                    "This window overlaps another window on the same day.");
        }
        schedule.replace(request.dayOfWeek(), request.startTime(), request.endTime(), request.slotMinutes(),
                clock.instant());
        return ScheduleResponse.of(schedules.saveAndFlush(schedule));
    }

    private ProviderProfile visible(CurrentUser caller, UUID providerId) {
        return (caller.isAdmin() ? profiles.findById(providerId) : profiles.findBookable(providerId))
                .orElseThrow(ResourceNotFoundException::new);
    }

    /**
     * Visibility first (404), then ownership (403), then a row lock on the provider so two
     * concurrent changes cannot both pass the overlap check.
     */
    private void lockForChange(CurrentUser caller, UUID providerId) {
        ProviderProfile profile = visible(caller, providerId);
        if (!caller.isAdmin() && !profile.isOwnedBy(caller.id())) {
            throw new AccessDeniedException("Not this provider's schedule");
        }
        profiles.findForUpdate(providerId).orElseThrow(ResourceNotFoundException::new);
    }
}
