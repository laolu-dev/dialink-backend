package com.tmdc.dialink.appointment;

import com.tmdc.dialink.provider.ProviderSchedule;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Where a requested start time lands in a provider's weekly windows (spec 8). Windows are
 * local times in the provider's zone, so the start is converted to that zone first. A start
 * is bookable when it is on the slot grid of a window that day (window start plus a whole
 * number of slots) and the whole slot ends within the window. The slot then lasts exactly
 * {@code slot_minutes} of real time, even across a daylight-saving change.
 */
final class SlotRules {

    private SlotRules() {
    }

    /** The end of the slot starting at {@code start}, or empty if no window offers that slot. */
    static Optional<Instant> endOfSlot(List<ProviderSchedule> windows, ZoneId zone, Instant start) {
        ZonedDateTime local = start.atZone(zone);
        LocalTime time = local.toLocalTime();
        if (time.getSecond() != 0 || time.getNano() != 0) {
            return Optional.empty();
        }
        int startSecond = time.toSecondOfDay();
        return windows.stream()
                .filter(window -> window.day() == local.getDayOfWeek())
                .filter(window -> fits(window, startSecond))
                .findFirst()
                .map(window -> start.plus(Duration.ofMinutes(window.getSlotMinutes())));
    }

    private static boolean fits(ProviderSchedule window, int startSecond) {
        int windowStart = window.getStartTime().toSecondOfDay();
        int slotSeconds = window.getSlotMinutes() * 60;
        return startSecond >= windowStart
                && (startSecond - windowStart) % slotSeconds == 0
                && startSecond + slotSeconds <= window.getEndTime().toSecondOfDay();
    }
}
