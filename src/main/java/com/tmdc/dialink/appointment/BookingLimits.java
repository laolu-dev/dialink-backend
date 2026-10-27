package com.tmdc.dialink.appointment;

import java.time.Duration;
import java.time.Instant;

/**
 * Limits on when and how much a patient can book (OPEN_QUESTIONS #28, approved 2026-10-27).
 * The time limits apply to everyone; admins are exempt from the counts, so they can book a
 * series on a patient's behalf. No overlapping appointments for one patient is enforced by
 * the {@code no_patient_overlap} exclusion constraint (V9).
 */
public final class BookingLimits {

    /** How far ahead a slot can be booked. */
    public static final Duration HORIZON = Duration.ofDays(90);
    /** Minimum time between booking and the start, so the provider can confirm. */
    public static final Duration MIN_NOTICE = Duration.ofHours(2);
    /** Upcoming REQUESTED or CONFIRMED appointments a patient may hold. */
    public static final int MAX_ACTIVE = 5;
    /** ... of which with one provider. */
    public static final int MAX_ACTIVE_PER_PROVIDER = 2;
    /** Longest range the free-slots endpoint answers for in one call. */
    public static final int MAX_AVAILABILITY_DAYS = 31;

    private BookingLimits() {
    }

    static void checkStart(Instant start, Instant now) {
        if (!start.isAfter(now)) {
            throw AppointmentProblems.startInPast();
        }
        if (start.isBefore(now.plus(MIN_NOTICE))) {
            throw AppointmentProblems.tooSoon();
        }
        if (start.isAfter(now.plus(HORIZON))) {
            throw AppointmentProblems.tooFarAhead();
        }
    }

    /** Whether a slot may be offered as free: same window as {@link #checkStart}. */
    static boolean bookable(Instant start, Instant now) {
        return !start.isBefore(now.plus(MIN_NOTICE)) && !start.isAfter(now.plus(HORIZON));
    }
}
