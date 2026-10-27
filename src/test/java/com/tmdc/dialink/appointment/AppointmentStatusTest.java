package com.tmdc.dialink.appointment;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static com.tmdc.dialink.appointment.AppointmentStatus.CANCELLED;
import static com.tmdc.dialink.appointment.AppointmentStatus.COMPLETED;
import static com.tmdc.dialink.appointment.AppointmentStatus.CONFIRMED;
import static com.tmdc.dialink.appointment.AppointmentStatus.NO_SHOW;
import static com.tmdc.dialink.appointment.AppointmentStatus.REQUESTED;
import static org.assertj.core.api.Assertions.assertThat;

class AppointmentStatusTest {

    @Test
    void onlyTheSpecTransitionsAreAllowed() {
        Set<String> allowed = Set.of(
                "REQUESTED>CONFIRMED", "CONFIRMED>COMPLETED", "REQUESTED>CANCELLED",
                "CONFIRMED>CANCELLED", "CONFIRMED>NO_SHOW");
        for (AppointmentStatus from : AppointmentStatus.values()) {
            for (AppointmentStatus to : AppointmentStatus.values()) {
                assertThat(from.canBecome(to)).as(from + " -> " + to).isEqualTo(allowed.contains(from + ">" + to));
            }
        }
    }

    @Test
    void terminalStatusesAreTheOnesThatFreeTheSlot() {
        assertThat(EnumSet.allOf(AppointmentStatus.class).stream().filter(AppointmentStatus::isTerminal))
                .containsExactlyInAnyOrder(CANCELLED, COMPLETED, NO_SHOW);
        assertThat(REQUESTED.isTerminal()).isFalse();
        assertThat(CONFIRMED.isTerminal()).isFalse();
    }
}
