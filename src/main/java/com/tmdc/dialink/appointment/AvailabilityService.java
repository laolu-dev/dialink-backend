package com.tmdc.dialink.appointment;

import com.tmdc.dialink.appointment.AppointmentDtos.SlotResponse;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.provider.ProviderProfile;
import com.tmdc.dialink.provider.ProviderProfileRepository;
import com.tmdc.dialink.provider.ProviderSchedule;
import com.tmdc.dialink.provider.ProviderScheduleRepository;
import com.tmdc.dialink.security.CurrentUser;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Free slots of a provider (OPEN_QUESTIONS #28): the schedule's slots, within the booking
 * window, minus the times taken by active appointments. Taken times come from the
 * {@code provider_busy_ranges} database function (V9), which sees past RLS but returns only
 * start and end times, so a patient learns that a slot is taken, never by whom.
 */
@Service
public class AvailabilityService {

    private final ProviderProfileRepository providers;
    private final ProviderScheduleRepository schedules;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AvailabilityService(ProviderProfileRepository providers, ProviderScheduleRepository schedules,
                               JdbcTemplate jdbc, Clock clock) {
        this.providers = providers;
        this.schedules = schedules;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** {@code from} and {@code to} are dates in the provider's time zone, both included; null {@code from} is today there. */
    @Transactional(readOnly = true)
    public PageResponse<SlotResponse> freeSlots(CurrentUser caller, UUID providerId, LocalDate from, LocalDate to,
                                                int page, int size) {
        ProviderProfile provider = (caller.isAdmin() ? providers.findById(providerId) : providers.findBookable(providerId))
                .orElseThrow(ResourceNotFoundException::new);
        ZoneId zone = provider.zone();
        Instant now = clock.instant();
        LocalDate first = from != null ? from : LocalDate.now(clock.withZone(zone));
        LocalDate last = to != null ? to : first;
        if (last.isBefore(first) || ChronoUnit.DAYS.between(first, last) >= BookingLimits.MAX_AVAILABILITY_DAYS) {
            throw ProblemException.badRequest("invalid-range", "Invalid date range",
                    "to must be on or after from, and the range at most " + BookingLimits.MAX_AVAILABILITY_DAYS + " days.");
        }

        List<ProviderSchedule> windows = schedules.findAllByProviderId(provider.getId());
        Instant rangeStart = first.atStartOfDay(zone).toInstant();
        Instant rangeEnd = last.plusDays(1).atStartOfDay(zone).toInstant();
        List<Instant[]> busy = jdbc.query("SELECT start_time, end_time FROM provider_busy_ranges(?, ?, ?)",
                (rs, n) -> new Instant[]{rs.getObject(1, OffsetDateTime.class).toInstant(),
                        rs.getObject(2, OffsetDateTime.class).toInstant()},
                provider.getId(), OffsetDateTime.ofInstant(rangeStart, zone), OffsetDateTime.ofInstant(rangeEnd, zone));

        List<SlotResponse> free = new ArrayList<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            for (ProviderSchedule window : windows) {
                if (window.day() == day.getDayOfWeek()) {
                    addFreeSlots(free, windows, window, day, zone, now, busy);
                }
            }
        }
        free.sort(Comparator.comparing(SlotResponse::startTime));

        int pageSize = Math.min(size, PageResponse.MAX_SIZE);
        int fromIndex = (int) Math.min((long) page * pageSize, free.size());
        List<SlotResponse> items = free.subList(fromIndex, Math.min(fromIndex + pageSize, free.size()));
        return PageResponse.of(new PageImpl<>(items, PageRequest.of(page, pageSize), free.size()), Function.identity());
    }

    private static void addFreeSlots(List<SlotResponse> free, List<ProviderSchedule> windows, ProviderSchedule window,
                                     LocalDate day, ZoneId zone, Instant now, List<Instant[]> busy) {
        Duration slot = Duration.ofMinutes(window.getSlotMinutes());
        for (LocalTime t = window.getStartTime();
             t.toSecondOfDay() + slot.toSeconds() <= window.getEndTime().toSecondOfDay();
             t = t.plus(slot)) {
            Instant start = day.atTime(t).atZone(zone).toInstant();
            // The same rules as booking: skips local times that do not exist on a daylight-saving day.
            Instant end = SlotRules.endOfSlot(windows, zone, start).orElse(null);
            if (end == null || !end.equals(start.plus(slot)) || !BookingLimits.bookable(start, now)) {
                continue;
            }
            boolean taken = busy.stream().anyMatch(b -> b[0].isBefore(end) && b[1].isAfter(start));
            if (!taken) {
                free.add(new SlotResponse(start, end));
            }
        }
    }
}
