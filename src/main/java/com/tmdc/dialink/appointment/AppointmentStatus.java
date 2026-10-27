package com.tmdc.dialink.appointment;

import java.util.Map;
import java.util.Set;

/**
 * Appointment lifecycle (spec 8). Any transition not listed here is rejected with 409:
 * <pre>
 * REQUESTED -> CONFIRMED -> COMPLETED
 * REQUESTED -> CANCELLED
 * CONFIRMED -> CANCELLED
 * CONFIRMED -> NO_SHOW
 * </pre>
 */
public enum AppointmentStatus {
    REQUESTED, CONFIRMED, CANCELLED, COMPLETED, NO_SHOW;

    private static final Map<AppointmentStatus, Set<AppointmentStatus>> NEXT = Map.of(
            REQUESTED, Set.of(CONFIRMED, CANCELLED),
            CONFIRMED, Set.of(COMPLETED, CANCELLED, NO_SHOW),
            CANCELLED, Set.of(),
            COMPLETED, Set.of(),
            NO_SHOW, Set.of());

    public boolean canBecome(AppointmentStatus next) {
        return NEXT.get(this).contains(next);
    }

    /** No further transitions. Only REQUESTED and CONFIRMED hold a slot. */
    public boolean isTerminal() {
        return NEXT.get(this).isEmpty();
    }
}
