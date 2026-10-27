package com.tmdc.dialink.appointment;

import com.tmdc.dialink.provider.ProviderSchedule;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SlotRulesTest {

    private static final ZoneId LAGOS = ZoneId.of("Africa/Lagos");
    /** A Monday. */
    private static final LocalDateTime MONDAY_9 = LocalDateTime.of(2030, 1, 7, 9, 0);

    private final List<ProviderSchedule> mondayMornings = List.of(window(DayOfWeek.MONDAY, "09:00", "12:00", 30));

    @Test
    void aSlotOnTheGridEndsOneSlotLater() {
        Instant start = MONDAY_9.plusMinutes(30).atZone(LAGOS).toInstant();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, start)).contains(start.plus(Duration.ofMinutes(30)));
    }

    @Test
    void theFirstAndLastSlotOfAWindowAreBookable() {
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9))).isPresent();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9.withHour(11).withMinute(30)))).isPresent();
    }

    @Test
    void aSlotThatWouldRunPastTheWindowIsRejected() {
        List<ProviderSchedule> ragged = List.of(window(DayOfWeek.MONDAY, "09:00", "10:45", 30));
        assertThat(SlotRules.endOfSlot(ragged, LAGOS, at(MONDAY_9.withHour(10).withMinute(0)))).isPresent();
        assertThat(SlotRules.endOfSlot(ragged, LAGOS, at(MONDAY_9.withHour(10).withMinute(30)))).isEmpty();
    }

    @Test
    void offGridBeforeOrAfterTheWindowAndOtherDaysAreRejected() {
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9.plusMinutes(15)))).as("off grid").isEmpty();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9.minusMinutes(30)))).as("before").isEmpty();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9.withHour(12)))).as("at window end").isEmpty();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9.plusDays(1)))).as("tuesday").isEmpty();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, at(MONDAY_9).plusSeconds(1))).as("seconds").isEmpty();
    }

    @Test
    void theWindowIsReadInTheProvidersZoneNotUtc() {
        // 09:00 in Lagos (UTC+1) is 08:00 UTC; 09:00 UTC is 10:00 in Lagos, also a slot, but 08:30 UTC is 09:30 there.
        Instant nineInLagos = at(MONDAY_9);
        assertThat(nineInLagos).isEqualTo(Instant.parse("2030-01-07T08:00:00Z"));
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, nineInLagos)).isPresent();
        assertThat(SlotRules.endOfSlot(mondayMornings, LAGOS, Instant.parse("2030-01-07T07:30:00Z"))).as("08:30 local").isEmpty();
    }

    @Test
    void aSlotKeepsItsRealLengthAcrossADaylightSavingChange() {
        // New York springs forward at 02:00 on 2030-03-10 (a Sunday): 01:00 + 60 real minutes is 03:00 local.
        ZoneId newYork = ZoneId.of("America/New_York");
        List<ProviderSchedule> night = List.of(window(DayOfWeek.SUNDAY, "01:00", "05:00", 60));
        Instant start = LocalDateTime.of(2030, 3, 10, 1, 0).atZone(newYork).toInstant();
        assertThat(SlotRules.endOfSlot(night, newYork, start)).contains(start.plus(Duration.ofHours(1)));
    }

    private static Instant at(LocalDateTime local) {
        return local.atZone(LAGOS).toInstant();
    }

    private static ProviderSchedule window(DayOfWeek day, String start, String end, int slotMinutes) {
        ProviderSchedule schedule = mock(ProviderSchedule.class);
        when(schedule.day()).thenReturn(day);
        when(schedule.getStartTime()).thenReturn(LocalTime.parse(start));
        when(schedule.getEndTime()).thenReturn(LocalTime.parse(end));
        when(schedule.getSlotMinutes()).thenReturn(slotMinutes);
        return schedule;
    }
}
